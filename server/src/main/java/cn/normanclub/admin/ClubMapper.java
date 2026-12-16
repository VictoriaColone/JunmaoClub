package cn.normanclub.admin;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ClubMapper {
    class Club {
        public String id, clubNo, name, status, ownerId, ownerName, username,merchantId;
        public Integer platformBps;
        public long createdAt, updatedAt, playerCount, productCount;
    }
    @Select("""
        SELECT c.id,c.club_no,c.name,c.status,c.owner_id,c.merchant_id,c.platform_bps,c.created_at,c.updated_at,s.name owner_name,s.username,
           (SELECT COUNT(DISTINCT q.player_id) FROM service_qualification q WHERE q.club_id=c.id) player_count,
           (SELECT COUNT(*) FROM product g WHERE g.club_id=c.id AND g.seller_type='club') product_count
        FROM operating_club c LEFT JOIN staff_account s ON s.id=c.owner_id AND s.club_id=c.id
        ORDER BY CASE WHEN c.id='official' THEN 0 WHEN c.status='pending' THEN 1 ELSE 2 END,c.created_at DESC,c.id
        """) List<Club> list();
    @Select("SELECT status FROM operating_club WHERE receipt_hash=#{receiptHash}")
    String status(String receiptHash);
    @Select("SELECT * FROM operating_club WHERE id=#{id} FOR UPDATE") Club lock(String id);
    // Only new applications serialize on this row. Reviews and product reads do not allocate numbers.
    @Select("SELECT club_no FROM operating_club WHERE id='official' FOR UPDATE") String lockNumberSeries();
    @Select("""
        SELECT club_no FROM operating_club
        WHERE club_no NOT IN ('000000','111111','222222','333333','444444','555555','666666','777777','888888','999999')
        ORDER BY club_no DESC LIMIT 1 FOR UPDATE
        """) String lastOrdinaryNumber();
    @Insert("INSERT INTO operating_club(id,club_no,name,reserved_name,receipt_hash,merchant_id,status,created_at,updated_at) VALUES(#{id},#{clubNo},#{name},#{reservedName},#{receiptHash},#{merchantId},'pending',#{now},#{now})")
    void insert(String id,String clubNo,String name,String reservedName,String receiptHash,String merchantId,long now);
    @Update("UPDATE staff_account SET disabled=FALSE WHERE id=#{owner} AND club_id=#{id}") int enable(String id,String owner);
    @Update("UPDATE operating_club SET platform_bps=#{bps},updated_at=#{now} WHERE id=#{id}") void terms(String id,int bps,long now);
    @Update("UPDATE operating_club SET reserved_name=NULL,owner_id=NULL WHERE id=#{id} AND status='pending'")
    int releaseName(String id);
    @Delete("DELETE FROM staff_account WHERE club_id=#{id} AND id=#{owner} AND disabled=TRUE")
    int discardPendingOwner(String id,String owner);
    @Update("UPDATE operating_club SET owner_id=#{ownerId} WHERE id=#{id} AND owner_id IS NULL")
    int owner(String id,String ownerId);
    @Update("UPDATE operating_club SET status=#{status},updated_at=#{now} WHERE id=#{id} AND id<>'official'")
    int change(String id,String status,long now);
    @Select("""
        SELECT COUNT(*) FROM club_order WHERE club_id=#{clubId}
        AND (status NOT IN ('completed','cancelled') OR refund_status IN ('pending','processing'))
        """) int outstanding(String clubId);
    @Update("UPDATE staff_account SET disabled=TRUE WHERE club_id=#{clubId}") void disable(String clubId);
    @Delete("DELETE FROM auth_session WHERE audience='staff' AND account_id IN (SELECT id FROM staff_account WHERE club_id=#{clubId})")
    void revoke(String clubId);
    @Update("""
        UPDATE qualification_application SET status='rejected',active_key=NULL,reviewed_at=#{now},review_note='俱乐部已清退'
        WHERE club_id=#{clubId} AND status IN ('pending','assessment')
        """) void closeApplications(String clubId,long now);
}
