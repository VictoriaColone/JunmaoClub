package cn.normanclub.business;

import cn.normanclub.common.ClubBrand;
import cn.normanclub.common.Inputs;
import cn.normanclub.common.ServiceText;
import cn.normanclub.security.Actor;
import java.util.*;
import java.util.function.Function;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.normanclub.common.ApiException.require;

@Service
public class HomeRankingService {
    public record Layout(int revision,String firstId,String secondId,String thirdId,String fourthId,String fifthId) {
        public List<String> slots(){return Arrays.asList(firstId,secondId,thirdId,fourthId,fifthId);}
        public List<String> ids(){return slots().stream().filter(Objects::nonNull).toList();}

        // Reserve the requested positions, filling holes with the next natural results.
        // When fewer than five matches exist, compact any remaining empty positions.
        public <T> List<T> arrange(List<T> source,Function<T,String> id) {
            var slots=slots();
            if(source.isEmpty()||ids().isEmpty())return source;
            var fixed=new HashMap<String,T>();
            var rest=new ArrayDeque<T>();
            for(T item:source){
                String key=id.apply(item);
                if(slots.contains(key))fixed.put(key,item);
                else rest.add(item);
            }
            var result=new ArrayList<T>(source.size());
            for(String key:slots){
                T item=fixed.get(key);
                if(item==null)item=rest.pollFirst();
                if(item!=null)result.add(item);
            }
            result.addAll(rest);
            return result;
        }
    }
    public record Option(String id,String name,String detail,boolean active) {}
    public record State(int revision,List<Option> slots) {}
    public static class Candidate {
        public String id,name,clubName,clubNo,gameId,serviceType,description;
        public Integer price;
    }

    @Mapper public interface Store {
        @Select("SELECT revision,first_id,second_id,third_id,fourth_id,fifth_id FROM home_ranking WHERE kind=#{kind}")
        Layout layout(String kind);

        @Update("""
            UPDATE home_ranking SET first_id=#{row.firstId},second_id=#{row.secondId},third_id=#{row.thirdId},
              fourth_id=#{row.fourthId},fifth_id=#{row.fifthId},revision=revision+1
            WHERE kind=#{kind} AND revision=#{row.revision}
            """)
        int save(String kind,Layout row);

        @Select("""
            <script>
            SELECT * FROM (
              <choose>
                <when test="kind == 'products'">
                  SELECT p.id,p.title AS name,p.description,p.price,p.service_type,p.game_id,c.name AS club_name,c.club_no
                  FROM product p JOIN operating_club c ON c.id=p.club_id
                  WHERE p.seller_type='club' AND p.active=TRUE AND c.status='active'
                </when>
                <when test="kind == 'clubs'">
                  SELECT id,name,name AS club_name,club_no FROM operating_club WHERE status='active'
                </when>
                <otherwise>
                  SELECT p.id,p.name,MIN(c.name) AS club_name,MIN(c.club_no) AS club_no
                  FROM service_profile p JOIN club_user u ON u.id=p.user_id
                  JOIN service_qualification q ON q.player_id=p.id
                  JOIN operating_club c ON c.id=q.club_id AND c.status='active'
                  WHERE p.approved=TRUE AND u.disabled=FALSE
                  <if test="search != null">
                    AND (LOWER(p.name) LIKE #{search} ESCAPE '!' OR LOWER(p.id) LIKE #{search} ESCAPE '!'
                      OR LOWER(c.name) LIKE #{search} ESCAPE '!' OR c.club_no LIKE #{search} ESCAPE '!')
                  </if>
                  GROUP BY p.id,p.name
                </otherwise>
              </choose>
            ) matches_list
            WHERE 1=1
            <if test="ids != null">
              AND id IN <foreach collection="ids" item="key" open="(" separator="," close=")">#{key}</foreach>
            </if>
            <if test="search != null and kind != 'members'">
              AND (LOWER(name) LIKE #{search} ESCAPE '!' OR LOWER(id) LIKE #{search} ESCAPE '!'
                OR LOWER(club_name) LIKE #{search} ESCAPE '!' OR club_no LIKE #{search} ESCAPE '!')
            </if>
            ORDER BY name,id LIMIT 80
            </script>
            """)
        List<Candidate> candidates(String kind,String search,List<String> ids);
    }

    private final Store db;
    private final AuditService audit;
    private final CatalogMapper catalog;
    private final HomeAdStore ads;
    private final java.time.Clock clock;
    public HomeRankingService(Store db,AuditService audit,CatalogMapper catalog,HomeAdStore ads,java.time.Clock clock){
        this.db=db;this.audit=audit;this.catalog=catalog;this.ads=ads;this.clock=clock;
    }

    private void authorize(Actor actor,String kind){
        actor.requireOfficialAdmin();
        require(Set.of("clubs","members","products").contains(kind),400,"请选择有效的首页列表");
    }
    public Layout layout(String kind){
        var value=db.layout(kind);
        require(value!=null,503,"广告位配置暂不可用");
        if("members".equals(kind))return value;
        var ids=value.slots();
        // The first configuration retires that position's legacy pin. Empty days use natural ordering.
        for(var position:ads.positions(kind,clock.millis())){
            ids.set(position.slotNo-1,null);
            if(position.id==null||!HomeAdMaterials.version(position).equals(position.materialHash))continue;
            ids.replaceAll(id->position.id.equals(id)?null:id);
            ids.set(position.slotNo-1,position.id);
        }
        if(ids.equals(value.slots()))return value;
        int revision=Objects.hash(value.revision(),ids)&Integer.MAX_VALUE;
        return new Layout(revision,ids.get(0),ids.get(1),ids.get(2),ids.get(3),ids.get(4));
    }

    private List<Option> options(String kind,String search,List<String> ids){
        if(ids!=null&&ids.isEmpty())return List.of();
        var gameNames=new HashMap<String,String>();
        for(var g:catalog.platformGames())gameNames.put(g.id,g.name);
        return db.candidates(kind,search,ids).stream()
            .filter(c->!kind.equals("products")||ServiceText.allowed(c.name)&&ServiceText.allowed(c.description))
            .map(c->{
                String detail=switch(kind){
                    case "clubs" -> "ID "+c.clubNo;
                    case "members" -> c.clubName;
                    default -> c.clubName+" · "+gameNames.getOrDefault(c.gameId,c.gameId)+" · "+
                            ("hourly".equals(c.serviceType)?"组队":"护航")+" · ¥"+String.format(Locale.ROOT,"%.2f",c.price/100.0);
                };
                String name=kind.equals("products")&&"000001".equals(c.clubNo)?ClubBrand.catalogTitle(c.name):c.name;
                return new Option(c.id,name,detail,true);
            }).toList();
    }
    public List<Option> search(Actor actor,String kind,String query){
        authorize(actor,kind);
        return options(kind,query==null||query.isBlank()?null:Inputs.like(query.toLowerCase(Locale.ROOT)),null);
    }
    @Transactional(readOnly=true)
    public State read(Actor actor,String kind){
        authorize(actor,kind);
        var row=layout(kind);
        var targets=new HashMap<String,Option>();
        for(var option:options(kind,null,row.ids()))targets.put(option.id,option);
        return new State(row.revision,row.slots().stream().map(id->id==null?null:targets.getOrDefault(id,
                new Option(id,"已不可用","已自动跳过，请清空或更换",false))).toList());
    }
    @Transactional
    public State save(Actor actor,String kind,Map<String,Object> body){
        authorize(actor,kind);
        actor.roles("admin");
        require("members".equals(kind),409,"商品和俱乐部广告位请通过已付款申请审核上架");
        var input=new Inputs(body,"expectedRevision","slots");
        int expected=input.integer("expectedRevision",0,Integer.MAX_VALUE-1);
        require(body.get("slots") instanceof List<?> list&&list.size()==5,400,"请提交前五个位置，自动位置留空");
        var slots=new ArrayList<String>();
        var used=new HashSet<String>();
        for(Object value:(List<?>)body.get("slots")){
            if(value==null){slots.add(null);continue;}
            require(value instanceof String id&&id.length()<=48,400,"位置标识不正确");
            String id=Inputs.identifier((String)value);
            require(used.add(id),400,"同一条目不能占用多个位置");
            slots.add(id);
        }
        var row=new Layout(expected,slots.get(0),slots.get(1),slots.get(2),slots.get(3),slots.get(4));
        var valid=new HashSet<String>();
        for(var option:options(kind,null,row.ids()))valid.add(option.id);
        require(used.equals(valid),400,"有条目已不可用，请更换或清空");
        require(db.save(kind,row)==1,409,"该列表已被其他管理员更新，请重新加载");
        audit.record(actor.name(),"更新首页广告位",kind,"手动设置 "+used.size()+" 个位置");
        return read(actor,kind);
    }
}
