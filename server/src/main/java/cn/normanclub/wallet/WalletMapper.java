package cn.normanclub.wallet;

import java.util.List;
import cn.normanclub.business.RevenueSql;
import cn.normanclub.common.ReportDateRange;
import org.apache.ibatis.annotations.*;

@Mapper
public interface WalletMapper {
    class Bank {public String playerId,holderCipher,numberCipher,bankName,lastFour,verificationProvider;public long updatedAt;}
    class PayeeQr {public String playerId,updatedBy;public byte[] qrImage;public long updatedAt;}
    class WithdrawalQr {public byte[] qrImage;}
    class Balance {public long total,pending,available,frozen,paid,simulation,virtualPending,virtualHolding;}
    class ClubBalance extends Balance {
        public String clubId,clubName;
        public int withdrawalDaysMask,freezeDays;
        WithdrawalPolicy policy(){return new WithdrawalPolicy(withdrawalDaysMask,freezeDays);}
    }
    class Income {public String incomeId,orderId,playerId,fundMode,clubId="official";public long amount,frozen,paid,releaseAt;public boolean blocked;}
    class Withdrawal {public String id,userId,playerId,playerName,requestKey,channel,status,holderCipher,numberCipher,bankName,lastFour,reviewNote,paymentReference,paymentNote,clubName;public String clubId="official";public long amount,createdAt,updatedAt;public Long paidAt;}
    class Allocation {public String incomeId;public long amount;}
    class Entry {public String id,playerId,fundMode,kind,referenceId,clubName,referralKind;public String clubId="official";public long amount,createdAt;}
    class PlatformFunds {public String source; public long amount,orderNet,memberCost,profit,clubReceivable,clubUnsettled,clubSettled,unpricedCount;}
    class MemberFundTotals {public long balance,withdrawing,withdrawn,totalCount;}
    class SourceFunds {public String source;public long balance,withdrawing,withdrawn;}
    class MemberFunds {public boolean hasH5,hasMini,hasUnknown;public String playerId,name;public long balance,withdrawing,withdrawn;}
    class SettlementReceipt {
        public String id,reference,sourceId,appId,offerId,payerScope,recordedBy;
        public long amount,allocated,paidAt,settledAt,recordedAt;
    }
    class SettlementAllocation {
        public String orderId,receiptId,releasedBy;
        public long amount,releasedAt;
    }
    class PendingSettlementOrder {
        public String orderId;
        public long orderAmount,memberAmount,clubAmount,allocatedAmount,requiredAmount,memberCount,finishedAt,withdrawableAt;
    }
    class CashSource {
        public String id,appId,offerId,openidCipher,reference;
        public int amount;
        public boolean standalone;
    }
    @Select("SELECT * FROM member_bank_account WHERE player_id=#{id}") Bank bank(String id);
    @Delete("DELETE FROM member_bank_account WHERE player_id=#{id}") void deleteBank(String id);
    @Insert("INSERT INTO member_bank_account(player_id,holder_cipher,number_cipher,bank_name,last_four,updated_at,verification_provider) VALUES(#{playerId},#{holderCipher},#{numberCipher},#{bankName},#{lastFour},#{updatedAt},#{verificationProvider})") void insertBank(Bank b);
    @Select("SELECT CASE WHEN EXISTS (SELECT 1 FROM member_wechat_payee_qr WHERE player_id=#{id}) THEN 1 ELSE 0 END") boolean hasWechatPayeeQr(String id);
    // The caller holds the member profile lock. Existing withdrawal snapshots are independent.
    default void replacePayeeQr(String playerId, byte[] image, String actor, long updatedAt) {
        deleteWechatPayeeQr(playerId);
        if (image == null) return;
        var row = new PayeeQr();
        row.playerId = playerId;
        row.qrImage = image;
        row.updatedBy = actor;
        row.updatedAt = updatedAt;
        insertWechatPayeeQr(row);
    }
    @Select("SELECT * FROM member_wechat_payee_qr WHERE player_id=#{id}") PayeeQr wechatPayeeQr(String id);
    @Delete("DELETE FROM member_wechat_payee_qr WHERE player_id=#{id}") void deleteWechatPayeeQr(String id);
    @Insert("INSERT INTO member_wechat_payee_qr(player_id,qr_image,updated_by,updated_at) VALUES(#{playerId},#{qrImage},#{updatedBy},#{updatedAt})") void insertWechatPayeeQr(PayeeQr qr);
    @Insert("INSERT INTO withdrawal_wechat_qr(withdrawal_id,qr_image) VALUES(#{withdrawalId},#{qrImage})") void insertWithdrawalWechatQr(@Param("withdrawalId") String withdrawalId,@Param("qrImage") byte[] qrImage);
    @Select("SELECT qr_image FROM withdrawal_wechat_qr WHERE withdrawal_id=#{id}") WithdrawalQr withdrawalWechatQr(String id);
    @Select("""
        SELECT CASE WHEN EXISTS (SELECT 1 FROM wallet_income
            WHERE player_id=#{id} AND fund_mode IN ('real','virtual_pending') AND amount>paid)
        OR EXISTS (SELECT 1 FROM withdrawal_request
            WHERE player_id=#{id} AND status='pending')
        THEN 1 ELSE 0 END
        """) boolean hasWalletObligations(String id);
    // Member withdrawal uses that member's verified income in the order's own club.
    String ORDER_ORIGIN="""
        EXISTS(SELECT 1 FROM club_order o WHERE o.id=w.order_id AND o.club_id=w.club_id
           AND o.status='completed' AND o.paid_at IS NOT NULL AND o.finished_at IS NOT NULL
           AND o.refund_status NOT IN ('pending','processing'))
        """;
    String READY_TO_WITHDRAW="(w.release_at<=#{now} AND w.blocked=FALSE AND "+ORDER_ORIGIN+")";
    String BALANCE_FIELDS="""
        COALESCE(SUM(CASE WHEN w.fund_mode='real' THEN w.amount ELSE 0 END),0) total,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' AND NOT
        """+READY_TO_WITHDRAW+"""
             THEN w.amount-w.frozen-w.paid ELSE 0 END),0) pending,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' AND
        """+READY_TO_WITHDRAW+"""
             THEN w.amount-w.frozen-w.paid ELSE 0 END),0) available,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' THEN w.frozen ELSE 0 END),0) frozen,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' THEN w.paid ELSE 0 END),0) paid,
        COALESCE(SUM(CASE WHEN w.fund_mode='simulation' THEN w.amount ELSE 0 END),0) simulation,
        COALESCE(SUM(CASE WHEN w.fund_mode='virtual_pending' THEN w.amount ELSE 0 END),0) virtual_pending,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' AND NOT
        """+READY_TO_WITHDRAW+"""
             AND EXISTS (SELECT 1 FROM wechat_virtual_settlement_allocation a WHERE a.order_id=w.order_id)
             THEN w.amount-w.frozen-w.paid ELSE 0 END),0) virtual_holding
        """;
    @Select("SELECT "+BALANCE_FIELDS+" FROM wallet_income w WHERE w.player_id=#{id}") Balance balance(String id,long now);
    @Select("SELECT "+BALANCE_FIELDS+" FROM wallet_income w WHERE w.player_id=#{id} AND w.club_id=#{clubId}") Balance clubBalance(String id,String clubId,long now);
    String CLUB_FIELDS="c.id club_id,c.name club_name,c.withdrawal_days_mask,c.freeze_days";
    @Select("SELECT "+CLUB_FIELDS+", "+BALANCE_FIELDS+"""
        FROM operating_club c LEFT JOIN wallet_income w ON w.club_id=c.id AND w.player_id=#{id}
        WHERE w.income_id IS NOT NULL OR EXISTS(SELECT 1 FROM service_qualification q WHERE q.club_id=c.id AND q.player_id=#{id})
        GROUP BY c.id,c.name,c.withdrawal_days_mask,c.freeze_days ORDER BY c.id,c.name
        """) List<ClubBalance> clubBalances(String id,long now);
    @Select("SELECT w.* FROM wallet_income w WHERE w.player_id=#{id} AND w.club_id=#{clubId} AND w.fund_mode='real' AND "+READY_TO_WITHDRAW+
        " AND w.amount>w.frozen+w.paid ORDER BY w.release_at,w.income_id FOR UPDATE") List<Income> available(String id,String clubId,long now);
    @Select("SELECT * FROM wallet_income WHERE order_id=#{id} ORDER BY player_id") List<Income> orderIncome(String id);
    @Select("SELECT * FROM wallet_income WHERE order_id=#{id} ORDER BY player_id FOR UPDATE") List<Income> lockOrderIncome(String id);
    @Select("SELECT * FROM wallet_income WHERE income_id=#{id} FOR UPDATE") Income income(String id);
    @Insert("INSERT INTO wallet_income(income_id,order_id,player_id,club_id,fund_mode,amount,release_at) VALUES(#{incomeId},#{orderId},#{playerId},#{clubId},#{fundMode},#{amount},#{releaseAt})") void insertIncome(Income i);
    @Update("UPDATE wallet_income SET amount=#{amount},frozen=#{frozen},paid=#{paid},blocked=#{blocked} WHERE income_id=#{incomeId}") void updateIncome(Income i);
    String WITHDRAWALS="SELECT w.*,c.name club_name FROM withdrawal_request w JOIN operating_club c ON c.id=w.club_id";
    @Select(WITHDRAWALS+" WHERE w.user_id=#{user} AND w.request_key=#{key}") Withdrawal request(String user,String key);
    @Select(WITHDRAWALS+" WHERE w.id=#{id}") Withdrawal withdrawal(String id);
    @Select("<script>"+WITHDRAWALS+" <where><if test='player!=null'>w.player_id=#{player}</if></where> ORDER BY w.created_at DESC,w.id DESC LIMIT 200</script>") List<Withdrawal> withdrawals(String player);
    @Select(WITHDRAWALS+" WHERE w.club_id=#{clubId} ORDER BY w.created_at DESC,w.id DESC LIMIT 200") List<Withdrawal> clubWithdrawals(String clubId);
    @Select("SELECT "+CLUB_FIELDS+" FROM operating_club c WHERE c.id=#{clubId}")
    ClubBalance withdrawalClub(String clubId);
    @Select("SELECT COUNT(*) FROM withdrawal_request WHERE player_id=#{id} AND status='pending'") int active(String id);
    @Select("SELECT COUNT(*) FROM withdrawal_request WHERE status='pending' AND club_id=#{clubId}") int pendingWithdrawalCount(String clubId);
    @Select("SELECT id FROM withdrawal_request WHERE payment_reference=#{reference}") String referenceOwner(String reference);
    @Insert("INSERT INTO withdrawal_request(id,user_id,player_id,player_name,club_id,request_key,channel,amount,status,holder_cipher,number_cipher,bank_name,last_four,created_at,updated_at) VALUES(#{id},#{userId},#{playerId},#{playerName},#{clubId},#{requestKey},#{channel},#{amount},#{status},#{holderCipher},#{numberCipher},#{bankName},#{lastFour},#{createdAt},#{updatedAt})") void insertWithdrawal(Withdrawal w);
    @Update("UPDATE withdrawal_request SET status=#{status},review_note=#{reviewNote},payment_reference=#{paymentReference},payment_note=#{paymentNote},updated_at=#{updatedAt},paid_at=#{paidAt} WHERE id=#{id}") void updateWithdrawal(Withdrawal w);
    @Insert("INSERT INTO withdrawal_allocation(withdrawal_id,income_id,amount) VALUES(#{withdrawal},#{income},#{amount})") void allocate(String withdrawal,String income,long amount);
    @Select("SELECT income_id,amount FROM withdrawal_allocation WHERE withdrawal_id=#{id} ORDER BY income_id") List<Allocation> allocations(String id);
    @Insert("INSERT INTO wallet_entry(id,player_id,club_id,fund_mode,kind,reference_id,amount,created_at) VALUES(#{id},#{playerId},#{clubId},#{fundMode},#{kind},#{referenceId},#{amount},#{createdAt})") void entry(Entry e);
    @Select("""
        SELECT e.*, c.name club_name, CASE WHEN o.referral_income_id=i.id THEN
          CASE WHEN EXISTS(SELECT 1 FROM order_member m WHERE m.order_id=o.id AND m.player_id=e.player_id)
               THEN 'combined' ELSE 'referral' END END AS referral_kind
        FROM wallet_entry e JOIN operating_club c ON c.id=e.club_id
        LEFT JOIN income_entry i ON e.kind='credit' AND i.id=e.reference_id AND i.player_id=e.player_id
        LEFT JOIN club_order o ON o.id=i.order_id AND o.club_id=e.club_id
        WHERE e.player_id=#{id} ORDER BY e.created_at DESC,e.id DESC LIMIT 100
        """) List<Entry> entries(String id);
    @Update("UPDATE income_entry SET amount=#{amount},status=#{status},paid_at=#{paidAt} WHERE id=#{id}") void syncIncome(String id,int amount,String status,Long paidAt);

    @Select("SELECT " + RevenueSql.SOURCE + " AS source, SUM(o.amount) amount, SUM(" + RevenueSql.NET + ") order_net,"
        + " SUM(o.earnings) member_cost,COALESCE(SUM(" + RevenueSql.CLUB_PROFIT + "),0) profit,"
        + " COALESCE(SUM(" + RevenueSql.CLUB_RECEIVABLE + "),0) club_receivable,"
        + " COALESCE(SUM(GREATEST(COALESCE("+ RevenueSql.CLUB_RECEIVABLE + ",0)-("+RevenueSql.CLUB_SETTLED+"),0)),0) club_unsettled,"
        + " COALESCE(SUM("+RevenueSql.CLUB_SETTLED+"),0) club_settled,COUNT(*)-COUNT("+RevenueSql.PLATFORM_PROFIT+") unpriced_count"
        + " FROM club_order o " + RevenueSql.PAYMENT
        + " WHERE o.club_id=#{clubId} AND " + RevenueSql.COMPLETED + RevenueSql.FINISHED_RANGE
        + " GROUP BY " + RevenueSql.SOURCE)
    List<PlatformFunds> platformSources(@Param("clubId") String clubId,@Param("dates") ReportDateRange dates);

    String MEMBER_FUND_AMOUNTS = """
        COALESCE(SUM(CASE WHEN w.fund_mode='virtual_pending' THEN w.amount
                         ELSE w.amount-w.frozen-w.paid END),0) balance,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' THEN w.frozen ELSE 0 END),0) withdrawing,
        COALESCE(SUM(CASE WHEN w.fund_mode='real' THEN w.paid ELSE 0 END),0) withdrawn
        """;
    String MEMBER_FUND_FILTER = "WHERE w.fund_mode IN ('real','virtual_pending') AND w.amount>0 AND w.club_id=#{clubId}"
        + RevenueSql.FINISHED_RANGE;

    @Select("SELECT " + MEMBER_FUND_AMOUNTS + ",COUNT(DISTINCT w.player_id) total_count FROM wallet_income w LEFT JOIN club_order o ON o.id=w.order_id "
        + MEMBER_FUND_FILTER)
    MemberFundTotals memberFundTotals(@Param("clubId") String clubId,@Param("dates") ReportDateRange dates);

    String MEMBER_ORIGIN = " FROM wallet_income w LEFT JOIN club_order o ON o.id=w.order_id " + RevenueSql.PAYMENT;

    @Select("SELECT " + RevenueSql.SOURCE + " AS source," + MEMBER_FUND_AMOUNTS + MEMBER_ORIGIN
        + MEMBER_FUND_FILTER + " GROUP BY " + RevenueSql.SOURCE)
    List<SourceFunds> memberSources(@Param("clubId") String clubId,@Param("dates") ReportDateRange dates);

    @Select("SELECT w.player_id,COALESCE(NULLIF(s.name,''),w.player_id) name,"
        + " MAX(CASE WHEN " + RevenueSql.SOURCE + "='h5' THEN 1 ELSE 0 END) has_h5,"
        + " MAX(CASE WHEN " + RevenueSql.SOURCE + "='mini' THEN 1 ELSE 0 END) has_mini,"
        + " MAX(CASE WHEN " + RevenueSql.SOURCE + "='unknown' THEN 1 ELSE 0 END) has_unknown,"
        + MEMBER_FUND_AMOUNTS + MEMBER_ORIGIN + " LEFT JOIN service_profile s ON s.id=w.player_id "
        + MEMBER_FUND_FILTER + """
         GROUP BY w.player_id,s.name ORDER BY balance DESC,w.player_id LIMIT #{limit} OFFSET #{offset}
        """)
    List<MemberFunds> memberFunds(@Param("clubId") String clubId,@Param("dates") ReportDateRange dates,
                                  @Param("limit") int limit,@Param("offset") long offset);

    @Select("""
        SELECT * FROM wechat_virtual_settlement_receipt
        ORDER BY (amount>allocated) DESC, settled_at DESC, id DESC LIMIT 200
        """) List<SettlementReceipt> virtualReceipts();
    @Select("SELECT * FROM wechat_virtual_settlement_receipt WHERE source_id=#{id}") SettlementReceipt virtualReceiptBySource(String id);
    @Insert("""
        INSERT INTO wechat_virtual_settlement_receipt(id,reference,source_id,app_id,offer_id,payer_scope,amount,paid_at,settled_at,recorded_by,recorded_at)
        VALUES(#{id},#{reference},#{sourceId},#{appId},#{offerId},#{payerScope},#{amount},#{paidAt},#{settledAt},#{recordedBy},#{recordedAt})
        """) void insertVirtualReceipt(SettlementReceipt receipt);
    @Update("""
        UPDATE wechat_virtual_settlement_receipt SET allocated=allocated+#{amount}
        WHERE id=#{id} AND allocated<=amount-#{amount}
        """) int allocateVirtualReceipt(String id,long amount);
    @Insert("""
        INSERT INTO wechat_virtual_settlement_allocation(order_id,receipt_id,amount,released_by,released_at)
        VALUES(#{orderId},#{receiptId},#{amount},#{releasedBy},#{releasedAt})
        """) void insertVirtualAllocation(SettlementAllocation allocation);
    @Update("""
        UPDATE wechat_virtual_settlement_allocation SET amount=amount+#{amount},released_by=#{releasedBy},released_at=#{releasedAt}
        WHERE order_id=#{orderId} AND receipt_id=#{receiptId}
        """) int addVirtualAllocation(SettlementAllocation allocation);
    @Select("SELECT COALESCE(SUM(amount),0) FROM wechat_virtual_settlement_allocation WHERE order_id=#{id}")
    long virtualAllocationTotal(String id);
    @Select("SELECT "+RevenueSql.VIRTUAL_ALLOCATED+" FROM club_order o WHERE o.id=#{id}")
    long validVirtualAllocationTotal(String id,long now);
    @Update("""
        UPDATE wallet_income SET fund_mode='real'
        WHERE income_id=#{id} AND fund_mode='virtual_pending' AND blocked=FALSE AND frozen=0 AND paid=0
        """) int releaseVirtualIncome(@Param("id") String id);
    @Select("""
        SELECT v.* FROM wechat_virtual_settlement_receipt v
        WHERE v.app_id=#{appId} AND v.offer_id=#{offerId} AND v.payer_scope=#{payerScope}
          AND paid_at<=#{orderPaidAt} AND allocated<amount
          AND (EXISTS (SELECT 1 FROM wechat_virtual_recharge r JOIN payment_attempt p ON p.id=r.payment_id
                 WHERE r.id=v.source_id AND p.user_id=#{buyerId} AND r.status IN ('paid','credited')
                   AND r.cash_refund_id IS NULL AND UPPER(r.channel_order_id)=v.reference)
               OR EXISTS (SELECT 1 FROM wechat_coin_wallet_recharge r WHERE r.id=v.source_id AND r.user_id=#{buyerId}
                   AND r.status='paid' AND r.cash_refund_id IS NULL AND UPPER(r.channel_order_id)=v.reference)
               OR (NOT EXISTS (SELECT 1 FROM wechat_virtual_recharge r WHERE r.id=v.source_id)
                   AND NOT EXISTS (SELECT 1 FROM wechat_coin_wallet_recharge r WHERE r.id=v.source_id)))
        ORDER BY v.id LIMIT 200 FOR UPDATE
        """) List<SettlementReceipt> lockAvailableReceipts(String appId,String offerId,String payerScope,String buyerId,long orderPaidAt);
    String CASH_SOURCES = """
        SELECT id,app_id,offer_id,openid_cipher,reference,amount,standalone
        FROM (
          SELECT r.id,c.app_id,c.offer_id,c.openid_cipher,r.channel_order_id reference,r.amount,FALSE standalone,r.created_at
          FROM wechat_virtual_recharge r JOIN payment_attempt p ON p.id=r.payment_id
          JOIN wechat_virtual_payment_context c ON c.payment_id=p.id
          WHERE p.user_id=#{userId} AND p.channel='wechat_virtual' AND c.app_id=#{appId} AND c.offer_id=#{offerId}
            AND r.status IN ('paid','credited') AND r.cash_refund_id IS NULL AND r.channel_order_id IS NOT NULL
          UNION ALL
          SELECT r.id,r.app_id,r.offer_id,r.openid_cipher,r.channel_order_id,r.coins*100,TRUE,r.created_at
          FROM wechat_coin_wallet_recharge r
          WHERE r.user_id=#{userId} AND r.app_id=#{appId} AND r.offer_id=#{offerId}
            AND r.status='paid' AND r.cash_refund_id IS NULL AND r.channel_order_id IS NOT NULL
        ) sources
        WHERE created_at<=#{orderPaidAt}
        """;
    String UNVERIFIED_CASH_SOURCES = CASH_SOURCES + """
          AND NOT EXISTS (SELECT 1 FROM wechat_virtual_settlement_receipt v WHERE v.source_id=sources.id)
        """;
    @Select("SELECT COUNT(*) FROM (" + UNVERIFIED_CASH_SOURCES + ") candidates")
    long unverifiedCashSourceCount(String userId,String appId,String offerId,long orderPaidAt);
    @Select(UNVERIFIED_CASH_SOURCES + " ORDER BY created_at DESC,id DESC LIMIT 4 OFFSET #{offset}")
    List<CashSource> unverifiedCashSources(String userId,String appId,String offerId,long orderPaidAt,long offset);
    @Select("SELECT openid_cipher FROM (" + CASH_SOURCES + ") candidates LIMIT 128")
    List<String> cashSourceIdentities(String userId,String appId,String offerId,long orderPaidAt);
    @Select("""
        SELECT EXISTS (SELECT 1 FROM wechat_virtual_recharge WHERE id=#{id})
            OR EXISTS (SELECT 1 FROM wechat_coin_wallet_recharge WHERE id=#{id})
        """) boolean localCashSourceExists(String id);
    @Select("""
        SELECT r.id,c.app_id,c.offer_id,c.openid_cipher,r.channel_order_id reference,r.amount,FALSE standalone
        FROM wechat_virtual_recharge r JOIN payment_attempt p ON p.id=r.payment_id
        JOIN wechat_virtual_payment_context c ON c.payment_id=p.id
        WHERE r.id=#{id} AND p.user_id=#{userId} AND p.channel='wechat_virtual' AND r.status IN ('paid','credited')
          AND r.cash_refund_id IS NULL AND r.channel_order_id IS NOT NULL FOR UPDATE
        """) CashSource lockTiedCashSource(String id,String userId);
    @Select("""
        SELECT id,app_id,offer_id,openid_cipher,channel_order_id reference,coins*100 amount,TRUE standalone
        FROM wechat_coin_wallet_recharge WHERE id=#{id} AND user_id=#{userId}
          AND status='paid' AND cash_refund_id IS NULL AND channel_order_id IS NOT NULL FOR UPDATE
        """) CashSource lockStandaloneCashSource(String id,String userId);
    String ALLOCATED_SUM="(SELECT COALESCE(SUM(a.amount),0) FROM wechat_virtual_settlement_allocation a WHERE a.order_id=o.id)";
    String PARTNER_REWARD="(CASE WHEN o.self_operated=TRUE THEN 0 ELSE COALESCE("+RevenueSql.CLUB_PROFIT+",0) END)";
    String REQUIRED_ALLOCATION="(o.earnings+"+PARTNER_REWARD+")";
    String PENDING_PARTNER_ALLOCATION="("+RevenueSql.POSITIVE_PARTNER_REWARD+" AND "+ALLOCATED_SUM+"<"+REQUIRED_ALLOCATION+")";
    @Select("""
        SELECT o.id order_id,o.amount order_amount,o.finished_at,
               SUM(w.amount) member_amount,MAX(COALESCE(
        """ + PARTNER_REWARD + """
               ,0)) club_amount,MAX(
        """ + ALLOCATED_SUM + """
               ) allocated_amount,MAX(
        """ + REQUIRED_ALLOCATION + """
               ) required_amount,COUNT(*) member_count,MAX(w.release_at) withdrawable_at
        FROM club_order o
        JOIN payment_attempt p ON p.id=o.payment_id AND p.order_id=o.id AND p.user_id=o.boss_id AND p.amount=o.amount
        JOIN wechat_virtual_payment_context c ON c.payment_id=p.id AND c.offer_id=p.merchant_id
        JOIN wallet_income w ON w.order_id=o.id
        WHERE o.status='completed' AND o.paid_at IS NOT NULL AND o.finished_at IS NOT NULL
          AND o.refund_status NOT IN ('pending','processing') AND p.channel='wechat_virtual'
          AND p.status='paid' AND p.currency='CNY' AND p.transaction_id=CONCAT('xpay:',p.id)
          AND (EXISTS(SELECT 1 FROM wallet_income z WHERE z.order_id=o.id AND z.amount>0 AND z.fund_mode='virtual_pending') OR
        """ + PENDING_PARTNER_ALLOCATION + """
               )
        GROUP BY o.id,o.amount,o.finished_at,o.referral_amount,o.referral_income_id,o.referrer_id
        HAVING SUM(CASE WHEN w.fund_mode IN ('virtual_pending','real') AND w.blocked=FALSE THEN 1 ELSE 0 END)=COUNT(*)
           AND COUNT(*)=
        """ + RevenueSql.PAYEE_COUNT + """
        ORDER BY o.finished_at,o.id LIMIT 200
        """) List<PendingSettlementOrder> pendingVirtualSettlementOrders();
    @Select("""
        SELECT o.id FROM club_order o JOIN payment_attempt p ON p.id=o.payment_id
        WHERE o.status='completed' AND o.paid_at IS NOT NULL AND o.refund_status NOT IN ('pending','processing')
          AND p.channel='wechat_virtual' AND p.status='paid'
          AND EXISTS (SELECT 1 FROM wallet_income w WHERE w.order_id=o.id AND w.blocked=FALSE AND
            ((w.fund_mode='virtual_pending' AND w.amount>0)
                OR (w.fund_mode IN ('virtual_pending','real') AND
        """ + PENDING_PARTNER_ALLOCATION + """
                 )))
          AND NOT EXISTS(SELECT 1 FROM background_task t WHERE t.type='VIRTUAL_SETTLEMENT' AND t.aggregate_id=o.id)
        ORDER BY o.finished_at,o.id LIMIT 100
        """) List<String> unqueuedVirtualSettlementOrders();
}
