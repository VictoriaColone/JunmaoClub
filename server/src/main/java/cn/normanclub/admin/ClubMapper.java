package cn.normanclub.admin;

import cn.normanclub.business.RevenueSql;
import cn.normanclub.wallet.WithdrawalPolicy;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface ClubMapper {
    class Club {
        public String id, clubNo, name, status, ownerId, ownerName, username;
        public Integer platformBps;
        public int defaultCommissionBps;
        public int referralBps;
        int withdrawalDaysMask, freezeDays;
        WithdrawalPolicy withdrawalPolicy(){return new WithdrawalPolicy(withdrawalDaysMask,freezeDays);}
        public boolean selfOperated, bankConfigured, wechatQrConfigured, alipayQrConfigured;
        public long createdAt, updatedAt, playerCount, productCount;
    }
    class Payout {
        public String id, bankName, bankHolder, bankCard;
        public byte[] wechatQr, alipayQr;
    }
    String TERMS = "id,club_no,name,status,owner_id,platform_bps,default_commission_bps,referral_bps,self_operated,created_at,updated_at,withdrawal_days_mask,freeze_days";
    @Select("""
        SELECT c.id,c.club_no,c.name,c.status,c.owner_id,c.platform_bps,c.default_commission_bps,c.referral_bps,c.self_operated,
           c.created_at,c.updated_at,s.name owner_name,s.username,
           (c.bank_name IS NOT NULL AND c.bank_holder IS NOT NULL AND c.bank_card IS NOT NULL) bank_configured,
           (c.wechat_qr IS NOT NULL) wechat_qr_configured,(c.alipay_qr IS NOT NULL) alipay_qr_configured,
           (SELECT COUNT(DISTINCT q.player_id) FROM service_qualification q WHERE q.club_id=c.id) player_count,
           (SELECT COUNT(*) FROM product g WHERE g.club_id=c.id AND g.seller_type='club') product_count
        FROM operating_club c LEFT JOIN staff_account s ON s.id=c.owner_id AND s.club_id=c.id
        ORDER BY CASE WHEN c.id='official' THEN 0 WHEN c.status='pending' THEN 1 ELSE 2 END,c.created_at DESC,c.id
        """) List<Club> list();
    @Select("SELECT status FROM operating_club WHERE receipt_hash=#{receiptHash}")
    String status(String receiptHash);
    @Select("SELECT "+TERMS+" FROM operating_club WHERE id=#{id}") Club find(String id);
    @Select("SELECT "+TERMS+" FROM operating_club WHERE id=#{id} FOR UPDATE") Club lock(String id);
    // Only new applications serialize on this row. Reviews and product reads do not allocate numbers.
    @Select("SELECT club_no FROM operating_club WHERE id='official' FOR UPDATE") String lockNumberSeries();
    @Select("""
        SELECT club_no FROM operating_club
        WHERE club_no NOT IN ('000000','111111','222222','333333','444444','555555','666666','777777','888888','999999')
        ORDER BY club_no DESC LIMIT 1 FOR UPDATE
        """) String lastOrdinaryNumber();
    @Insert("""
        INSERT INTO operating_club(id,club_no,name,reserved_name,receipt_hash,default_commission_bps,referral_bps,
            bank_name,bank_holder,bank_card,wechat_qr,alipay_qr,status,created_at,updated_at)
        VALUES(#{id},#{clubNo},#{name},#{reservedName},#{receiptHash},#{defaultCommissionBps},LEAST(200,#{defaultCommissionBps}),
            #{payout.bankName},#{payout.bankHolder},#{payout.bankCard},#{payout.wechatQr},#{payout.alipayQr},'pending',#{now},#{now})
        """)
    void insert(String id,String clubNo,String name,String reservedName,String receiptHash,int defaultCommissionBps,Payout payout,long now);
    @Select("SELECT id,bank_name,bank_holder,bank_card,wechat_qr,alipay_qr FROM operating_club WHERE id=#{id}")
    Payout payout(String id);
    @Update("""
        UPDATE operating_club SET bank_name=#{payout.bankName},bank_holder=#{payout.bankHolder},bank_card=#{payout.bankCard},
            wechat_qr=#{payout.wechatQr},alipay_qr=#{payout.alipayQr},updated_at=#{now} WHERE id=#{id}
        """)
    void updatePayout(String id,Payout payout,long now);
    @Update("UPDATE staff_account SET disabled=FALSE WHERE id=#{owner} AND club_id=#{id}") int enable(String id,String owner);
    @Update("UPDATE operating_club SET platform_bps=#{bps},updated_at=#{now} WHERE id=#{id}") void terms(String id,int bps,long now);
    @Update("UPDATE operating_club SET default_commission_bps=#{bps},referral_bps=#{referralBps},updated_at=#{now} WHERE id=#{id}")
    void defaultCommission(String id,int bps,int referralBps,long now);
    @Update("UPDATE operating_club SET withdrawal_days_mask=#{mask},freeze_days=#{days},updated_at=#{now} WHERE id=#{id}")
    int updateWithdrawalSettings(String id,int mask,int days,long now);
    @Update("UPDATE operating_club SET self_operated=#{selfOperated},updated_at=#{now} WHERE id=#{id}")
    void selfOperated(String id,boolean selfOperated,long now);
    String MEMBER_RATES = """
        (CASE WHEN q.club_id='official' THEN p.commission_bps ELSE COALESCE(s.commission_bps,1500) END)
        FROM service_qualification q
        JOIN service_profile p ON p.id=q.player_id
        LEFT JOIN club_member_setting s ON s.club_id=q.club_id AND s.player_id=q.player_id
        WHERE q.club_id=#{id}
        """;
    @Select("SELECT MIN"+MEMBER_RATES)
    Integer minMemberCommission(String id);
    @Select("SELECT MAX"+MEMBER_RATES)
    Integer maxMemberCommission(String id);
    @Update("UPDATE operating_club SET reserved_name=NULL,owner_id=NULL WHERE id=#{id} AND status='pending'")
    int releaseName(String id);
    @Delete("DELETE FROM staff_account WHERE club_id=#{id} AND id=#{owner} AND disabled=TRUE")
    int discardPendingOwner(String id,String owner);
    @Update("UPDATE operating_club SET owner_id=#{ownerId} WHERE id=#{id} AND owner_id IS NULL")
    int owner(String id,String ownerId);
    @Update("UPDATE operating_club SET status=#{status},updated_at=#{now} WHERE id=#{id}")
    int change(String id,String status,long now);
    @Select("""
        SELECT COUNT(*) FROM club_order WHERE club_id=#{clubId}
        AND (status NOT IN ('completed','cancelled') OR refund_status IN ('pending','processing'))
        """) int outstanding(String clubId);
    @Select("""
        SELECT CASE WHEN EXISTS (
            SELECT 1 FROM club_order o
        """+RevenueSql.PAYMENT+"""
            WHERE o.club_id=#{clubId} AND o.self_operated=FALSE AND
        """+RevenueSql.COMPLETED+"""
              AND NOT EXISTS (SELECT 1 FROM club_service_settlement s WHERE s.order_id=o.id)
              AND (COALESCE(
        """+RevenueSql.CLUB_RECEIVABLE+"""
                ,-1)<>0)
        ) OR EXISTS (
            SELECT 1 FROM wallet_income w WHERE w.club_id=#{clubId} AND w.fund_mode IN ('real','virtual_pending') AND w.amount>w.paid
        ) OR EXISTS (
            SELECT 1 FROM withdrawal_request WHERE club_id=#{clubId} AND status='pending'
        ) THEN 1 ELSE 0 END
        """) boolean financialObligations(String clubId);
    @Update("UPDATE staff_account SET disabled=TRUE WHERE club_id=#{clubId}") void disable(String clubId);
    @Delete("DELETE FROM auth_session WHERE audience='staff' AND account_id IN (SELECT id FROM staff_account WHERE club_id=#{clubId})")
    void revoke(String clubId);
    @Update("""
        UPDATE qualification_application SET status='rejected',active_key=NULL,reviewed_at=#{now},review_note='俱乐部已清退'
        WHERE club_id=#{clubId} AND status IN ('pending','assessment')
        """) void closeApplications(String clubId,long now);
}
