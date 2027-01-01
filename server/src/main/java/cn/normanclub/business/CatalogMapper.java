package cn.normanclub.business;

import java.util.List;
import org.apache.ibatis.annotations.*;
import cn.normanclub.business.Rows.*;

@Mapper
public interface CatalogMapper {
    class ClubOption {
        public String id, clubNo, name;
        @com.fasterxml.jackson.annotation.JsonIgnore public Integer platformBps;
        @com.fasterxml.jackson.annotation.JsonIgnore public int defaultCommissionBps;
        @com.fasterxml.jackson.annotation.JsonIgnore public int referralBps;
        @com.fasterxml.jackson.annotation.JsonIgnore public boolean selfOperated,checkoutEnabled,payoutConfigured;
    }
    @Select("SELECT id,club_no,name FROM operating_club WHERE status='active' ORDER BY CASE WHEN id='official' THEN 0 ELSE 1 END, name")
    List<ClubOption> activeClubs();
    class ClubCard extends ClubOption {
        public int favoriteCount, memberCount;
        public List<ClubOffer> offers;
    }
    record ClubOffer(String gameId,String serviceType,int minPrice) {}
    // Count people separately from qualifications and products. A multi-game member counts once.
    @Select("""
        SELECT c.id,c.club_no,c.name,COALESCE(f.n,0) AS favorite_count,COALESCE(m.n,0) AS member_count
        FROM operating_club c
        LEFT JOIN (SELECT f.club_id,COUNT(*) AS n FROM club_follow f
                   JOIN club_user u ON u.id=f.user_id AND u.disabled=FALSE AND u.closed_at IS NULL
                   GROUP BY f.club_id) f ON f.club_id=c.id
        LEFT JOIN (SELECT q.club_id,COUNT(DISTINCT q.player_id) AS n FROM service_qualification q
                   JOIN service_profile p ON p.id=q.player_id AND p.approved=TRUE
                   JOIN club_user u ON u.id=p.user_id AND u.disabled=FALSE AND u.closed_at IS NULL
                   GROUP BY q.club_id) m ON m.club_id=c.id
        WHERE c.status='active' ORDER BY CASE WHEN c.id='official' THEN 0 ELSE 1 END,c.name,c.id
        """)
    List<ClubCard> clubCards();
    @Select("SELECT id FROM club_user WHERE id=#{user} AND disabled=FALSE AND closed_at IS NULL FOR UPDATE")
    String lockFollower(String user);
    @Select("""
        SELECT f.club_id FROM club_follow f JOIN operating_club c ON c.id=f.club_id
        WHERE f.user_id=#{user} AND c.status='active' ORDER BY f.created_at DESC, f.club_id
        """)
    List<String> followedClubs(String user);
    @Insert("""
        INSERT INTO club_follow(user_id,club_id,created_at) VALUES(#{user},#{club},#{now})
        ON DUPLICATE KEY UPDATE club_id=#{club}
        """)
    void followClub(String user,String club,long now);
    @Delete("DELETE FROM club_follow WHERE user_id=#{user} AND club_id=#{club}")
    void unfollowClub(String user,String club);
    String PAYOUT_CONFIGURED = """
        ((bank_name IS NOT NULL AND bank_holder IS NOT NULL AND bank_card IS NOT NULL)
            OR wechat_qr IS NOT NULL OR alipay_qr IS NOT NULL)
        """;
    String CHECKOUT_ENABLED = "(status='active' AND (self_operated OR (platform_bps IS NOT NULL AND "+PAYOUT_CONFIGURED+")))";
    String CLUB_TERMS="id,club_no,name,platform_bps,default_commission_bps,referral_bps,self_operated,"+CHECKOUT_ENABLED+" AS checkout_enabled,"+PAYOUT_CONFIGURED+" AS payout_configured";
    @Select("SELECT "+CLUB_TERMS+" FROM operating_club WHERE id='official' AND status='active'")
    ClubOption officialClub();
    @Select("SELECT "+CLUB_TERMS+" FROM operating_club WHERE id=#{id} AND status='active' FOR UPDATE")
    ClubOption lockActiveClub(String id);
    @Select("SELECT "+CLUB_TERMS+" FROM operating_club WHERE id=#{id} AND status IN ('active','paused') FOR UPDATE")
    ClubOption lockClubTerms(String id);
    @Select("SELECT "+CHECKOUT_ENABLED+" FROM operating_club WHERE id=#{id}")
    Boolean checkoutEnabled(String id);
    @Select("SELECT id FROM operating_club WHERE club_no=#{number} AND status='active'") String activeClubId(String number);
    @Insert("""
        INSERT INTO club_member_setting(club_id,player_id,available,commission_bps) VALUES(#{club},#{id},FALSE,#{bps})
        ON DUPLICATE KEY UPDATE available=FALSE,commission_bps=#{bps}
        """)
    void initSetting(String club,String id,int bps);
    @Update("UPDATE club_member_setting SET available=#{available},commission_bps=#{bps} WHERE club_id=#{club} AND player_id=#{id}")
    void updateSetting(String club,String id,boolean available,int bps);
    @Delete("DELETE FROM service_qualification WHERE player_id=#{id} AND club_id=#{club}")
    void revokeClub(String club,String id);
    class EscortSummary extends Profile { public boolean hasAvatar,followed; public Integer voiceDurationMs; }
    class Enrollment { public String phoneCipher, nicknameKey; }

    @Select("SELECT nickname_key,phone_cipher FROM member_enrollment WHERE player_id=#{id}")
    Enrollment enrollment(String id);

    @Insert("INSERT INTO member_enrollment(player_id,nickname_key,phone_cipher) VALUES(#{id},#{key},#{phone})")
    void enroll(String id, String key, String phone);

    @Update("UPDATE service_profile SET name=#{name},gender=#{gender} WHERE id=#{id}")
    void setInitialMemberProfile(String id,String name,String gender);

    @Update("UPDATE member_enrollment SET phone_cipher=#{phone} WHERE player_id=#{id} AND phone_cipher IS NULL")
    void completeEnrollmentPhone(String id, String phone);

    @Select("SELECT duration_ms FROM member_voice WHERE player_id=#{id}")
    Integer voiceDuration(String id);

    @Select("""
        SELECT v.clip FROM member_voice v JOIN service_profile p ON p.id=v.player_id
        JOIN club_user u ON u.id=p.user_id
        WHERE p.id=#{id} AND p.approved=TRUE AND u.disabled=FALSE
          AND EXISTS (SELECT 1 FROM service_qualification q JOIN operating_club c ON c.id=q.club_id AND c.status='active' WHERE q.player_id=p.id)
        """)
    Voice voice(String id);
    class Voice { public byte[] clip; }

    @Insert("""
        INSERT INTO member_voice(player_id,clip,duration_ms) VALUES(#{id},#{clip},#{ms})
        ON DUPLICATE KEY UPDATE clip=#{clip},duration_ms=#{ms}
        """)
    void saveVoice(String id, byte[] clip, int ms);

    @Delete("DELETE FROM member_voice WHERE player_id=#{id}")
    void deleteVoice(String id);

    class EscortAvatar { public byte[] escortJpeg; }

    String DIRECTORY_CLUBS="""
        <if test="clubs != null">
            AND q.club_id IN <foreach collection="clubs" item="club" open="(" separator="," close=")">#{club}</foreach>
        </if>
        <if test="follower != null">
            AND EXISTS (SELECT 1 FROM club_follow f WHERE f.user_id=#{follower} AND f.club_id=q.club_id)
        </if>
        """;

    @Select("""
        <script>
        SELECT p.*, (a.escort_jpeg IS NOT NULL) AS has_avatar, v.duration_ms AS voice_duration_ms,
          EXISTS(SELECT 1 FROM user_follow f JOIN service_profile me ON me.id=f.follower_id
                 WHERE me.user_id=#{viewerId} AND f.target_id=p.id) AS followed
        FROM service_profile p JOIN club_user u ON u.id=p.user_id
        LEFT JOIN account_avatar a ON a.user_id=p.user_id
        LEFT JOIN member_voice v ON v.player_id=p.id
        WHERE p.approved=TRUE AND u.disabled=FALSE
        <if test="gender != null">AND p.gender=#{gender}</if>
        <!-- Public details and a club's member directory include the viewer. Recruitment lists do not. -->
        <if test="viewerId != null and id == null and (clubs == null or clubs.size() != 1 or type != null or follower != null)">
          AND p.user_id != #{viewerId}
        </if>
        <if test="id != null">AND p.id=#{id}</if>
        <if test="search != null">AND LOWER(p.name) LIKE #{search} ESCAPE '!'</if>
        AND EXISTS (SELECT 1 FROM service_qualification q JOIN operating_club c ON c.id=q.club_id AND c.status='active' WHERE q.player_id=p.id
            """+DIRECTORY_CLUBS+"""
            <if test="game != null">AND q.game_id=#{game}</if>
            <if test="type != null">AND q.service_type=#{type}</if>)
        ORDER BY
        <if test="pins != null and pins.size() > 0">
          CASE WHEN p.id IN <foreach collection="pins" item="pin" open="(" separator="," close=")">#{pin}</foreach> THEN 0 ELSE 1 END,
        </if>
        p.available DESC,p.created_at DESC,p.id LIMIT 200
        </script>
        """)
    List<EscortSummary> escorts(String viewerId,String id,String game,String type,String search,List<String> clubs,String follower,List<String> pins,String gender);

    @Select("""
        SELECT a.escort_jpeg FROM account_avatar a
        JOIN service_profile p ON p.user_id=a.user_id JOIN club_user u ON u.id=p.user_id
        WHERE p.id=#{id} AND p.approved=TRUE AND u.disabled=FALSE AND a.escort_jpeg IS NOT NULL
          AND EXISTS (SELECT 1 FROM service_qualification q JOIN operating_club c ON c.id=q.club_id AND c.status='active' WHERE q.player_id=p.id)
        """)
    EscortAvatar escortAvatar(String id);
    @Select("SELECT * FROM service_profile WHERE user_id=#{userId}") Profile byUser(String userId);
    @Select("SELECT * FROM service_profile WHERE id=#{id}") Profile profile(String id);
    @Select("SELECT * FROM service_profile WHERE id=#{id} FOR UPDATE") Profile lockProfile(String id);
    @Select("SELECT COUNT(*) FROM club_user WHERE id=#{id} AND disabled=FALSE") int activeAccount(String id);
    @Select("SELECT COUNT(*) FROM club_user WHERE id=#{id} AND closed_at IS NULL") int openAccount(String id);
    @Select("SELECT p.* FROM service_profile p JOIN club_user u ON u.id=p.user_id WHERE u.closed_at IS NULL AND (#{clubId} IS NULL OR EXISTS(SELECT 1 FROM service_qualification q WHERE q.club_id=#{clubId} AND q.player_id=p.id)) ORDER BY p.created_at DESC,p.id LIMIT 1000") List<Profile> profiles(String clubId);
    @Insert("INSERT INTO service_profile(id,user_id,name,subtitle,game_ids,tags,rating,completed,price,commission_bps,color,avatar,available,approved,bio,created_at) VALUES(#{id},#{userId},#{name},#{subtitle},#{gameIds},#{tags},#{rating},#{completed},#{price},#{commissionBps},#{color},#{avatar},#{available},#{approved},#{bio},#{createdAt})") void insertProfile(Profile p);
    @Update("UPDATE service_profile SET name=#{name},game_ids=#{gameIds},price=#{price},commission_bps=#{commissionBps},available=#{available},approved=#{approved} WHERE id=#{id}") void updateProfile(Profile p);
    String CERTS="""
        SELECT q.*, c.name club_name,
          CASE WHEN q.club_id='official' THEN p.available ELSE COALESCE(s.available,FALSE) END AS available,
          CASE WHEN q.club_id='official' THEN p.commission_bps ELSE COALESCE(s.commission_bps,1500) END AS commission_bps
        FROM service_qualification q JOIN service_profile p ON p.id=q.player_id
        JOIN operating_club c ON c.id=q.club_id AND c.status IN ('active','paused')
        LEFT JOIN club_member_setting s ON s.club_id=q.club_id AND s.player_id=q.player_id
        """;
    @Select(CERTS+" WHERE q.player_id=#{id}") List<Qualification> qualifications(String id);
    @Select(CERTS+" WHERE (#{club} IS NULL OR q.club_id=#{club}) AND (#{publicOnly}=FALSE OR c.status='active')")
    List<Qualification> allQualifications(String club, boolean publicOnly);
    @Select("<script>"+CERTS+"""
        WHERE c.status='active' AND q.player_id IN
        <foreach collection="players" item="player" open="(" separator="," close=")">#{player}</foreach>
        """+DIRECTORY_CLUBS+"</script>")
    List<Qualification> directoryQualifications(List<String> players,List<String> clubs,String follower);
    @Select(CERTS+" WHERE q.player_id=#{id} AND q.club_id=#{club} AND q.service_type=#{type} AND q.game_id=#{game}")
    Qualification certificate(String id,String club,String type,String game);
    @Insert("INSERT INTO service_qualification(club_id,player_id,service_type,game_id,granted_at) VALUES(#{clubId},#{playerId},#{serviceType},#{gameId},#{grantedAt})") void grant(Qualification q);
    @Delete("DELETE FROM service_qualification WHERE player_id=#{id}") void revoke(String id);
    @Select("SELECT * FROM product WHERE id=#{id} AND seller_type='club'") Product product(String id);
    @Select("SELECT * FROM product WHERE id=#{id} AND seller_type='club' FOR UPDATE") Product lockProduct(String id);
    String PRODUCT_FROM="""
        FROM product q JOIN operating_club c ON c.id=q.club_id
        WHERE q.seller_type='club' AND q.active=TRUE AND c.status='active'
        """;
    @Select("<script>SELECT q.*,c.club_no "+PRODUCT_FROM+"""
        <if test="productId != null">AND q.id=#{productId}</if>
        ORDER BY q.created_at DESC,q.id LIMIT 500
        </script>
        """)
    List<Product> publicProducts(String productId);

    @Select("""
        <script>SELECT DISTINCT q.play_category FROM product q JOIN operating_club c ON c.id=q.club_id
        WHERE q.club_id=#{club} AND q.seller_type='club' AND q.active=TRUE AND c.status='active'
        <if test="game != null">AND q.game_id=#{game}</if>
        ORDER BY q.play_category</script>
        """)
    List<String> playCategories(String club,String game);

    String SORT_VALUE="""
        <choose>
          <when test="sort == 'priceAsc' or sort == 'priceDesc'">q.price</when>
          <when test="sort == 'heatAsc' or sort == 'heatDesc'">q.heat</when>
          <otherwise>q.created_at</otherwise>
        </choose>
        """;
    // Use the purchased copies, never the number of service hours.
    // Keep the aggregate scoped to matching products and out of the order write path.
    @Select("""
        <script>
        SELECT q.* FROM (
            SELECT q.*,c.club_no,
              (SELECT COALESCE(SUM(o.copies),0) FROM club_order o
               WHERE o.product_id=q.id AND o.club_id=q.club_id AND o.paid_at IS NOT NULL
                 AND o.status NOT IN ('cancelled','unpaid')
                 AND NOT (o.refund_status='refunded' AND COALESCE(o.refund_amount,o.amount) &gt;= o.amount)) AS heat
        """+PRODUCT_FROM+DIRECTORY_CLUBS+"""
        <if test="type != null">AND q.service_type=#{type}</if>
        <if test="category != null">AND q.play_category=#{category}</if>
        <if test="game != null">AND q.game_id=#{game}</if>
        <if test="search != null">
            AND (LOWER(q.title) LIKE #{search} ESCAPE '!' OR LOWER(q.description) LIKE #{search} ESCAPE '!'
                OR LOWER(q.play_category) LIKE #{search} ESCAPE '!' OR LOWER(c.name) LIKE #{search} ESCAPE '!' OR c.club_no LIKE #{search} ESCAPE '!'
                <if test="matchingGames.size() > 0">
                    OR q.game_id IN <foreach collection="matchingGames" item="g" open="(" separator="," close=")">#{g}</foreach>
                </if>)
        </if>
        ) q
        <if test="afterId != null">
            WHERE ("""+SORT_VALUE+"""
                <choose><when test="ascending">&gt;</when><otherwise>&lt;</otherwise></choose> #{afterValue}
                OR ("""+SORT_VALUE+"""
                    =#{afterValue} AND q.id &gt; #{afterId}))
            <if test="pins.size() > 0">
                AND q.id NOT IN <foreach collection="pins" item="pin" open="(" separator="," close=")">#{pin}</foreach>
            </if>
        </if>
        ORDER BY
        <if test="afterId == null and pins.size() > 0">
            CASE WHEN q.id IN <foreach collection="pins" item="pin" open="(" separator="," close=")">#{pin}</foreach> THEN 0 ELSE 1 END,
        </if>
        """+SORT_VALUE+"""
        <choose><when test="ascending">ASC</when><otherwise>DESC</otherwise></choose>,q.id LIMIT #{fetchSize}
        </script>
        """)
    List<Product> productPage(String type,String game,List<String> clubs,String follower,String search,
                              List<String> matchingGames,long afterValue,String afterId,int fetchSize,List<String> pins,
                              String category,String sort,boolean ascending);
    @Select("SELECT * FROM product WHERE seller_type='club' AND club_id=#{clubId} ORDER BY created_at DESC,id") List<Product> adminProducts(String clubId);
    @Update("UPDATE product SET title=#{title},description=#{description},price=#{price},play_category=#{playCategory},cover_key=#{coverKey},active=#{active} WHERE id=#{id} AND seller_type='club'") void updateProduct(Product product);
    @Insert("INSERT INTO product(club_id,id,seller_type,seller_name,game_id,service_type,title,description,price,task,active,created_at,play_category,cover_key) VALUES(#{clubId},#{id},'club',#{sellerName},#{gameId},#{serviceType},#{title},#{description},#{price},#{task},#{active},#{createdAt},#{playCategory},#{coverKey})") void insertProduct(Product p);
    @Insert("INSERT INTO product_cover(product_id,jpeg) VALUES(#{id},#{jpeg})") void insertCover(String id,byte[] jpeg);
    @Delete("DELETE FROM product_cover WHERE product_id=#{id}") void deleteCover(String id);
    class ProductCover {
        public String title,description,playCategory;
        public byte[] jpeg;
    }
    @Select("""
        SELECT p.title,p.description,p.play_category,pc.jpeg
        FROM product p JOIN product_cover pc ON p.id=pc.product_id JOIN operating_club c ON c.id=p.club_id
        WHERE p.id=#{id} AND p.seller_type='club' AND p.cover_key=#{version} AND c.status='active'
            AND ((#{staffClub} IS NULL AND p.active=TRUE) OR p.club_id=#{staffClub})
        """)
    ProductCover productCover(String id,String version,String staffClub);
    @Select("<script>SELECT a.*,c.name AS club_name FROM qualification_application a JOIN operating_club c ON c.id=a.club_id <if test='!staff'>WHERE a.user_id=#{userId}</if><if test='staff'>WHERE a.club_id=#{clubId}</if> ORDER BY a.created_at DESC LIMIT 500</script>") List<Application> applications(boolean staff,String userId,String clubId);
    @Select("SELECT COUNT(*) FROM qualification_application WHERE club_id=#{clubId} AND status IN ('pending','assessment')") int pendingApplicationCount(String clubId);
    @Select("""
        SELECT * FROM qualification_application WHERE player_id=#{playerId} AND club_id=#{clubId}
        AND service_type=#{type} AND status IN ('pending','assessment')
        """)
    List<Application> pendingForPlayer(String playerId,String clubId,String type);
    @Select("SELECT * FROM qualification_application WHERE id=#{id}") Application application(String id);
    @Select("SELECT * FROM qualification_application WHERE id=#{id} FOR UPDATE") Application lockApplication(String id);
    @Insert("INSERT INTO qualification_application(club_id,id,user_id,player_id,name,service_type,game_ids,introduction,status,active_key,created_at) VALUES(#{clubId},#{id},#{userId},#{playerId},#{name},#{serviceType},#{gameIds},#{introduction},#{status},#{activeKey},#{createdAt})") void insertApplication(Application a);
    @Update("UPDATE qualification_application SET status=#{status},active_key=#{activeKey},score=#{score},review_note=#{reviewNote},reviewed_at=#{reviewedAt} WHERE id=#{id}") void updateApplication(Application a);

    class PlatformGame {
        public String id;
        public String name;
        public String shortCode;
        public String color;
        public String tagline;
        public String regions;
        public byte[] iconImage;
        public String iconMime;
        public long iconVersion;
        public int sortOrder;
        public long createdAt;
        public long updatedAt;
    }

    @Select("SELECT id,name,short_code,color,tagline,regions,icon_mime,icon_version,sort_order,created_at,updated_at FROM platform_game ORDER BY sort_order ASC,created_at ASC,id ASC")
    List<PlatformGame> platformGames();
    @Select("SELECT id,name,short_code,color,tagline,regions,icon_mime,icon_version,sort_order,created_at,updated_at FROM platform_game WHERE id=#{id}")
    PlatformGame platformGame(String id);
    @Select("SELECT id,name,short_code,color,tagline,regions,icon_mime,icon_version,sort_order,created_at,updated_at FROM platform_game WHERE id=#{id} FOR UPDATE")
    PlatformGame lockPlatformGame(String id);
    @Select("SELECT id,icon_image,icon_mime,icon_version FROM platform_game WHERE id=#{id}")
    PlatformGame platformGameIcon(String id);
    @Select("SELECT COUNT(*) FROM platform_game")
    int platformGameCount();
    @Select("SELECT COUNT(*) FROM platform_game WHERE name=#{name} AND id<>#{excludeId}")
    int platformGameNameConflict(String name,String excludeId);
    @Insert("INSERT INTO platform_game(id,name,short_code,color,tagline,regions,icon_image,icon_mime,icon_version,sort_order,created_at,updated_at) VALUES(#{id},#{name},#{shortCode},#{color},#{tagline},#{regions},#{iconImage},#{iconMime},#{iconVersion},#{sortOrder},#{createdAt},#{updatedAt})")
    void insertPlatformGame(PlatformGame game);
    @Update("UPDATE platform_game SET name=#{name},short_code=#{shortCode},color=#{color},tagline=#{tagline},regions=#{regions},sort_order=#{sortOrder},updated_at=#{updatedAt} WHERE id=#{id}")
    void updatePlatformGame(PlatformGame game);
    @Update("UPDATE platform_game SET icon_image=#{iconImage},icon_mime=#{iconMime},icon_version=#{iconVersion},updated_at=#{updatedAt} WHERE id=#{id}")
    void updatePlatformGameIcon(PlatformGame game);
    @Delete("DELETE FROM platform_game WHERE id=#{id}")
    void deletePlatformGame(String id);
    @Select("SELECT (SELECT COUNT(*) FROM product WHERE game_id=#{id}) + (SELECT COUNT(*) FROM club_order WHERE game_id=#{id}) + (SELECT COUNT(*) FROM service_qualification WHERE game_id=#{id}) + (SELECT COUNT(*) FROM qualification_application WHERE game_ids LIKE #{pattern})")
    int gameReferenceCount(String id,String pattern);
}
