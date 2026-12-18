package cn.normanclub.business;

import cn.normanclub.common.Inputs;
import cn.normanclub.security.Actor;
import cn.normanclub.security.Crypto;
import java.util.*;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static cn.normanclub.common.ApiException.require;
import static cn.normanclub.business.Rows.map;

@Service
public class ClubBannerService {
    public static class Banner {
        public String id,kind,playerId;
        public int positionNo;
    }
    public static class Media {
        public byte[] coverJpeg,activityJpeg;
    }
    public record Member(String id,String name) {}

    @Mapper
    public interface Store {
        String QUALIFIED="""
            SELECT p.id,p.name FROM service_profile p JOIN club_user u ON u.id=p.user_id
             WHERE p.approved=TRUE AND u.disabled=FALSE AND u.closed_at IS NULL
               AND EXISTS (SELECT 1 FROM service_qualification q WHERE q.player_id=p.id AND q.club_id=#{club})
            """;
        String VISIBLE="""
            FROM club_banner b JOIN operating_club c ON c.id=b.club_id
            WHERE b.club_id=#{club} AND c.status='active' AND (b.kind='activity' OR EXISTS (
            """+QUALIFIED+" AND p.id=b.player_id)) ";
        @Select(QUALIFIED+" ORDER BY p.name,p.id") List<Member> members(String club);
        @Select(QUALIFIED+" AND p.id=#{id}") Member member(String club,String id);
        @Select("SELECT b.id,b.kind,b.player_id,b.position_no "+VISIBLE+"ORDER BY b.position_no")
        List<Banner> visible(String club);
        @Select("""
            <script>SELECT <choose><when test="cover">b.cover_jpeg</when><otherwise>b.activity_jpeg</otherwise></choose>
            """+VISIBLE+" AND b.id=#{id}</script>")
        Media media(String club,String id,boolean cover);
        @Select("SELECT id,kind,player_id,position_no FROM club_banner WHERE club_id=#{club} ORDER BY position_no")
        List<Banner> all(String club);
        @Select("SELECT cover_jpeg,activity_jpeg FROM club_banner WHERE club_id=#{club} AND id=#{id}")
        Media existing(String club,String id);
        @Delete("DELETE FROM club_banner WHERE club_id=#{club} AND id=#{id}") int delete(String club,String id);
        @Insert("""
            INSERT INTO club_banner(id,club_id,position_no,kind,player_id,cover_jpeg,activity_jpeg)
            VALUES(#{id},#{club},#{slot},#{kind},#{player},#{cover},#{activity})
            """)
        void insert(String id,String club,int slot,String kind,String player,byte[] cover,byte[] activity);
    }

    private final Store db;
    private final CatalogMapper catalog;
    private final AuditService audit;
    public ClubBannerService(Store db,CatalogMapper catalog,AuditService audit){
        this.db=db;this.catalog=catalog;this.audit=audit;
    }
    public List<Banner> visible(String club){return db.visible(Inputs.identifier(club));}

    public byte[] image(String club,String id,String part){
        boolean cover="cover".equals(part);
        require(cover||"activity".equals(part),404,"图片不存在");
        var data=db.media(Inputs.identifier(club),Inputs.identifier(id),cover);
        byte[] image=data==null?null:cover?data.coverJpeg:data.activityJpeg;
        require(image!=null,404,"内容已下架");
        return image;
    }

    @Transactional(readOnly=true)
    public Map<String,Object> settings(Actor actor){
        actor.roles("admin");
        var club=actor.clubId();
        return map("clubId",club,"banners",db.all(club),"members",db.members(club));
    }

    @Transactional
    public Map<String,Object> save(Actor actor,Map<String,Object> body){
        actor.roles("admin");
        var in=new Inputs(body,"clubId","positionNo","expectedId","kind","playerId","cover","activity");
        String club=in.text("clubId",1,48);
        actor.requireClub(club);
        int slot=in.integer("positionNo",1,6);
        String expected=in.optional("expectedId",48),kind=in.text("kind",1,12);
        boolean member=kind.equals("member");
        require(member||kind.equals("activity"),400,"请选择轮播类型");
        require(member?!in.has("activity"):!in.has("playerId"),400,"轮播内容与类型不符");
        String player=member?Inputs.identifier(in.text("playerId",1,48)):null;
        byte[] cover=in.has("cover")?BannerImage.decode(in.text("cover",1,180000),true):null;
        byte[] activity=in.has("activity")?BannerImage.decode(in.text("activity",1,580000),false):null;

        // A slot is replaced atomically. Stale editors cannot overwrite the last published revision.
        require(catalog.lockActiveClub(club)!=null,409,"俱乐部当前未营业");
        var current=db.all(club).stream().filter(b->b.positionNo==slot).findFirst().orElse(null);
        require(current==null?expected.isEmpty():current.id.equals(expected),409,"轮播已更新，请刷新后重试");
        if(member){
            var target=db.member(club,player);
            require(target!=null&&target.id().equals(player),400,"请选择本俱乐部在册成员");
        }
        if(current!=null){
            var media=db.existing(club,expected);
            if(cover==null)cover=media.coverJpeg;
            if(!member&&activity==null)activity=media.activityJpeg;
            require(db.delete(club,expected)==1,409,"轮播已更新，请重试");
        }
        require(cover!=null,400,"请上传轮播图");
        require(member||activity!=null,400,"请上传活动长图");
        db.insert(Crypto.id("ad_"),club,slot,kind,player,cover,activity);
        audit.record(actor.name(),"保存俱乐部轮播",club,"位置 "+slot);
        return settings(actor);
    }

    @Transactional
    public Map<String,Object> remove(Actor actor,String id){
        actor.roles("admin");
        String club=actor.clubId();
        require(catalog.lockActiveClub(club)!=null,409,"俱乐部当前未营业");
        require(db.delete(club,Inputs.identifier(id))==1,404,"轮播已移除或更新");
        audit.record(actor.name(),"删除俱乐部轮播",club,id);
        return settings(actor);
    }
}
