package cn.normanclub.business;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface HomeAdStore {
    record Slot(int slotNo,int dailyPrice,boolean enabled,int revision) {}
    record Block(int slotNo,String targetId,long startsAt,long endsAt) {}
    class Card {
        public String id,clubId,clubNo,clubName,title,description,playCategory,gameId,serviceType,coverKey;
        public int price;
    }
    class Position extends Card {
        public int slotNo;
        public String materialHash;
    }
    class Booking {
        public String id,clubId,ownerId,requestKey,kind,targetId,clubName,clubNo,title,itemDetail,coverKey,materialHash;
        public String status,merchantId,siteOrigin,codeUrl,transactionId,reviewerId,reason,channelRefundId;
        public int slotNo,slotRevision,dailyPrice,periodDays,amount,attempts;
        public long startsAt,billFrom,endsAt,expiresAt,createdAt,updatedAt;
        public Long nextCheck,paidAt,reviewedAt,refundedAt;
        public boolean syncError;
    }

    // Serialize short reservations per list. This also protects against booking one card in two slots.
    @Select("SELECT revision FROM home_ranking WHERE kind=#{kind} FOR UPDATE")
    int lockKind(String kind);
    @Select("SELECT COUNT(*) FROM operating_club WHERE id=#{club} AND owner_id=#{owner} AND status='active'")
    int isOwner(String club,String owner);
    @Select("SELECT slot_no,daily_price,enabled,revision FROM home_ad_slot WHERE kind=#{kind} ORDER BY slot_no")
    List<Slot> slots(String kind);
    @Update("""
        UPDATE home_ad_slot SET daily_price=#{s.dailyPrice},enabled=#{s.enabled},revision=revision+1
        WHERE kind=#{kind} AND slot_no=#{s.slotNo} AND revision=#{s.revision}
        """)
    int configure(String kind,Slot s);

    @Select("""
        <script>
        <choose><when test="kind == 'products'">
        SELECT p.id,p.club_id,c.name AS club_name,c.club_no,p.title,p.description,p.play_category,p.game_id,p.service_type,p.cover_key,p.price
        FROM product p JOIN operating_club c ON c.id=p.club_id
        WHERE p.club_id=#{club} AND c.status='active' AND p.active=TRUE AND p.seller_type='club'
        <if test="id != null">AND p.id=#{id}</if>
        ORDER BY p.created_at DESC,p.id
        </when><otherwise>
        SELECT id,id AS club_id,name AS club_name,club_no,name AS title FROM operating_club
        WHERE id=#{club} AND status='active' <if test="id != null">AND id=#{id}</if>
        </otherwise></choose>
        </script>
        """)
    List<Card> cards(String kind,String club,String id);

    @Select("""
        SELECT slot_no,target_id,starts_at,ends_at FROM home_ad_booking
        WHERE kind=#{kind} AND ends_at>#{start} AND starts_at<#{end}
          AND (status='approved' OR (status='pending' AND bill_from>#{now}) OR (status='unpaid' AND expires_at>#{now}))
        """)
    List<Block> blocked(String kind,long start,long end,long now);

    // One read for all five positions, regardless of how many are booked. Never fetch payment data for the catalog.
    @Select("""
        <script>
        SELECT s.slot_no,b.material_hash,c.name AS club_name,c.club_no,c.id AS club_id,
        <choose><when test="kind == 'products'">
            p.id,p.title,p.description,p.play_category,p.game_id,p.service_type,p.cover_key,p.price
        </when><otherwise>c.id,c.name AS title</otherwise></choose>
        FROM home_ad_slot s LEFT JOIN home_ad_booking b ON b.kind=s.kind AND b.slot_no=s.slot_no
            AND b.status='approved' AND b.starts_at&lt;=#{now} AND b.ends_at&gt;#{now}
        LEFT JOIN operating_club c ON c.id=b.club_id AND c.status='active'
        <if test="kind == 'products'">
        LEFT JOIN product p ON p.id=b.target_id AND p.club_id=c.id AND p.active=TRUE AND p.seller_type='club'
        </if>
        WHERE s.kind=#{kind} AND s.revision&gt;0
        </script>
        """)
    List<Position> positions(String kind,long now);

    @Insert("""
        INSERT INTO home_ad_booking(id,club_id,owner_id,request_key,kind,slot_no,slot_revision,target_id,club_name,club_no,
          title,item_detail,cover_key,material_hash,daily_price,period_days,amount,starts_at,bill_from,ends_at,expires_at,status,merchant_id,site_origin,
          next_check,created_at,updated_at)
        VALUES(#{id},#{clubId},#{ownerId},#{requestKey},#{kind},#{slotNo},#{slotRevision},#{targetId},#{clubName},#{clubNo},
          #{title},#{itemDetail},#{coverKey},#{materialHash},#{dailyPrice},#{periodDays},#{amount},#{startsAt},#{billFrom},#{endsAt},#{expiresAt},
          #{status},#{merchantId},#{siteOrigin},#{nextCheck},#{createdAt},#{updatedAt})
        """)
    void insert(Booking booking);
    @Select("SELECT * FROM home_ad_booking WHERE id=#{id}")
    Booking get(String id);
    @Select("SELECT * FROM home_ad_booking WHERE id=#{id} FOR UPDATE")
    Booking lock(String id);
    @Select("SELECT * FROM home_ad_booking WHERE club_id=#{club} AND request_key=#{key}")
    Booking existing(String club,String key);
    @Update("UPDATE home_ad_booking SET code_url=#{code} WHERE id=#{id} AND status='unpaid' AND code_url IS NULL")
    int qr(String id,String code);
    @Update("""
        UPDATE home_ad_booking SET status=#{status},transaction_id=#{transactionId},paid_at=#{paidAt},
          reviewer_id=#{reviewerId},reviewed_at=#{reviewedAt},reason=#{reason},channel_refund_id=#{channelRefundId},
          refunded_at=#{refundedAt},next_check=#{nextCheck},updated_at=#{updatedAt},attempts=#{attempts},
          sync_error=#{syncError},code_url=NULL WHERE id=#{id}
        """)
    void save(Booking booking);

    String FILTER = """
        FROM home_ad_booking WHERE kind=#{kind}
        <choose><when test="club != null">AND club_id=#{club}</when>
        <otherwise>AND paid_at IS NOT NULL</otherwise></choose>
        <if test="status != null">AND status=#{status}</if>
        """;
    @Select("<script>SELECT COUNT(*) "+FILTER+"</script>")
    int count(String kind,String club,String status);
    @Select("<script>SELECT * "+FILTER+"""
        ORDER BY CASE WHEN status='pending' THEN 0 ELSE 1 END,
          CASE WHEN status='pending' THEN bill_from ELSE 0 END, created_at DESC,id LIMIT 20 OFFSET #{offset}
        </script>
        """)
    List<Booking> history(String kind,String club,String status,int offset);
    @Select("SELECT id FROM home_ad_booking WHERE next_check<=#{now} ORDER BY next_check LIMIT 20")
    List<String> due(long now);
    @Update("UPDATE home_ad_booking SET next_check=#{until} WHERE id=#{id} AND next_check<=#{now}")
    int claim(String id,long now,long until);
    @Update("""
        UPDATE home_ad_booking SET attempts=attempts+1,next_check=#{next},sync_error=#{error}
        WHERE id=#{b.id} AND status=#{b.status} AND next_check=#{b.nextCheck}
        """)
    void later(Booking b,long next,boolean error);
}
