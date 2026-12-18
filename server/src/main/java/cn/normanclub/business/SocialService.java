package cn.normanclub.business;

import cn.normanclub.auth.AuthMapper;
import cn.normanclub.auth.AvatarImage;
import cn.normanclub.common.Inputs;
import cn.normanclub.security.Actor;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static cn.normanclub.business.Rows.map;
import static cn.normanclub.common.ApiException.require;

@Service
public class SocialService {
    public static class Card {
        public String id, name;
        public byte[] userJpeg;
        public boolean followed, member;
        public long createdAt;
    }

    @Mapper
    public interface Store {
        String ACTIVE = " JOIN club_user u ON u.id=p.user_id AND u.disabled=FALSE AND u.closed_at IS NULL ";
        String MEMBER = """
            p.approved=TRUE AND EXISTS (SELECT 1 FROM service_qualification q
            JOIN operating_club c ON c.id=q.club_id AND c.status='active' WHERE q.player_id=p.id)
            """;
        @Select("SELECT COUNT(*) FROM user_follow f JOIN service_profile p ON p.id=f.target_id"
            + ACTIVE + " WHERE f.follower_id=#{me}")
        long following(String me);
        @Select("SELECT COUNT(*) FROM user_follow f JOIN service_profile p ON p.id=f.follower_id"
            + ACTIVE + " WHERE f.target_id=#{me}")
        long fans(String me);
        @Select("SELECT COUNT(*) FROM club_follow f JOIN operating_club c ON c.id=f.club_id AND c.status='active' WHERE f.user_id=#{user}")
        long favorites(String user);

        @Select("""
            <script>
            SELECT p.id,u.name,a.user_jpeg,f.created_at,(
            """ + MEMBER + """
            ) AS member_visible,
            EXISTS (SELECT 1 FROM user_follow r WHERE r.follower_id=#{me} AND r.target_id=p.id) AS followed
            FROM user_follow f JOIN service_profile p ON
            <choose>
              <when test="fans">f.target_id=#{me} AND p.id=f.follower_id</when>
              <otherwise>f.follower_id=#{me} AND p.id=f.target_id</otherwise>
            </choose>
            """ + ACTIVE + """
            LEFT JOIN account_avatar a ON a.user_id=u.id
            <if test="time!=null">WHERE f.created_at &lt; #{time} OR (f.created_at=#{time} AND p.id &gt; #{last})</if>
            ORDER BY f.created_at DESC,p.id LIMIT 13
            </script>
            """)
        @Results(@Result(column="member_visible",property="member"))
        List<Card> cards(String me,boolean fans,Long time,String last);

        @Select("SELECT COUNT(*) FROM service_profile p"+ACTIVE+" WHERE p.id=#{target} AND (("+MEMBER+
                ") OR EXISTS (SELECT 1 FROM user_follow f WHERE f.target_id=#{me} AND f.follower_id=p.id))")
        int canFollow(String me,String target);
        @Insert("""
            INSERT INTO user_follow(follower_id,target_id,created_at) VALUES(#{me},#{target},#{now})
            ON DUPLICATE KEY UPDATE target_id=#{target}
            """)
        void follow(String me,String target,long now);
        @Delete("DELETE FROM user_follow WHERE follower_id=#{me} AND target_id=#{target}")
        void unfollow(String me,String target);
    }

    private final Store db;
    private final AuthMapper accounts;
    private final CatalogMapper catalog;
    private final Clock clock;
    public SocialService(Store db,AuthMapper accounts,CatalogMapper catalog,Clock clock){
        this.db=db;this.accounts=accounts;this.catalog=catalog;this.clock=clock;
    }

    private static String self(Actor actor){
        actor.user();
        require(actor.playerId()!=null,404,"用户资料不存在");
        return actor.playerId();
    }

    @Transactional(readOnly=true)
    public Map<String,Object> summary(Actor actor){
        String me=self(actor);
        return map("userId",actor.id(),"following",db.following(me),"fans",db.fans(me),"favorites",db.favorites(actor.id()));
    }

    @Transactional(readOnly=true)
    public Map<String,Object> list(Actor actor,String kind,String cursor){
        String me=self(actor);
        require("following".equals(kind)||"fans".equals(kind),400,"列表类型无效");
        Long time=null;
        String last=null;
        if(cursor!=null){
            require(cursor.matches("[0-9]{1,18}:[A-Za-z0-9_-]{1,48}"),400,"列表游标无效");
            int split=cursor.indexOf(':');
            time=Long.valueOf(cursor.substring(0,split));
            last=cursor.substring(split+1);
        }
        var rows=db.cards(me,kind.equals("fans"),time,last);
        var items=rows.stream().limit(12).map(row->map("id",row.id,"name",row.name,
            "avatar",AvatarImage.view(row.userJpeg),"member",row.member,"following",row.followed)).toList();
        return map("userId",actor.id(),"items",items,"nextCursor",rows.size()>12?rows.get(11).createdAt+":"+rows.get(11).id:null);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Map<String,Object> set(Actor actor,Map<String,Object> body){
        String me=self(actor);
        var in=new Inputs(body,"expectedUserId","profileId","following");
        require(actor.id().equals(in.text("expectedUserId",1,48)),409,"登录账号已变化");
        String target=Inputs.identifier(in.text("profileId",1,48));
        boolean following=in.bool("following");
        var profile=catalog.profile(target);
        require(profile!=null&&profile.id.equals(target),404,"用户不可用");
        require(!actor.id().equals(profile.userId),400,"不能关注自己");
        // Serialize both directions and account closure in the same account lock order.
        for(String id:List.of(actor.id(),profile.userId).stream().sorted().toList()){
            var user=accounts.lockUser(id);
            require(user!=null&&!user.disabled&&user.closedAt==null,404,"用户不可用");
        }
        if(following){
            require(db.canFollow(me,target)>0,404,"该用户暂不可关注");
            db.follow(me,target,clock.millis());
        }else db.unfollow(me,target);
        return summary(actor);
    }
}
