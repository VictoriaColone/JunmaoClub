package cn.normanclub.admin;

import cn.normanclub.business.CatalogMapper;
import cn.normanclub.business.RevenueSql;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Read-only projections. Keep contact data, payment identifiers and account settings out of reports. */
@Mapper
public interface ClubReportMapper {
    class Filter {
        public String clubId,term,source,orderId;
        public long offset,now;
        public Long finishedBefore;
        public int size;
    }
    class Attribution {
        public String clubId,clubNo,clubName;
    }
    class PlayerRow extends Attribution {
        public String playerId,name;
        public boolean available,hourly,escort;
        public long joinedAt;
    }
    class OrderRow extends Attribution {
        public String orderId,productTitle,gameName,serviceType,playerName,bossName,status,refundStatus,source;
        public long amount,createdAt;
        public Long paidAt;
    }
    class RevenueRow extends Attribution {
        public String orderId,productTitle,source;
        public long amount,orderNet,memberCost,finishedAt;
        public Integer platformBps;
        public Long platformProfit,clubProfit,clubReceivable;
        public long clubUnsettled,clubSettled;
        public boolean selfOperated,settlementEligible;
        public String settlementBlockReason;
    }
    class Totals {
        public long totalCount,amount,orderNet,memberCost,platformProfit,clubProfit,clubReceivable,unpricedCount,clubUnsettled,clubSettled;
        public long settlementEligibleCount,settlementEligibleAmount;
        public long ownProfit;
    }

    String PLAYERS = """
         FROM service_qualification q
         JOIN operating_club c ON c.id=q.club_id
         JOIN service_profile s ON s.id=q.player_id
         JOIN club_user u ON u.id=s.user_id
         LEFT JOIN club_member_setting m ON m.club_id=q.club_id AND m.player_id=q.player_id
         WHERE (#{clubId} IS NULL OR c.id=#{clubId})
           AND (s.name LIKE #{term} ESCAPE '!' OR c.name LIKE #{term} ESCAPE '!' OR c.club_no LIKE #{term} ESCAPE '!')
        """;
    @Select("SELECT COUNT(*) FROM (SELECT q.club_id,q.player_id " + PLAYERS + " GROUP BY q.club_id,q.player_id) entries")
    long playerCount(Filter filter);
    @Select("""
        SELECT q.club_id,c.name club_name,c.club_no,q.player_id,s.name,MIN(q.granted_at) joined_at,
          MAX(CASE WHEN q.service_type='hourly' THEN 1 ELSE 0 END) hourly,
          MAX(CASE WHEN q.service_type='escort' THEN 1 ELSE 0 END) escort,
          MAX(CASE WHEN c.status='active' AND s.approved=TRUE AND u.disabled=FALSE
                AND ((c.id='official' AND s.available=TRUE) OR (c.id<>'official' AND m.available=TRUE))
              THEN 1 ELSE 0 END) available
        """ + PLAYERS + """
         GROUP BY q.club_id,c.name,c.club_no,q.player_id,s.name
         ORDER BY joined_at DESC,q.club_id,q.player_id LIMIT #{size} OFFSET #{offset}
        """)
    List<PlayerRow> players(Filter filter);

    String ORDERS = " FROM club_order o JOIN operating_club c ON c.id=o.club_id " + RevenueSql.PAYMENT + """
         WHERE (#{clubId} IS NULL OR o.club_id=#{clubId})
           AND (#{orderId} IS NULL OR o.id=#{orderId})
           AND (#{source}='all' OR
        """ + RevenueSql.SOURCE + """
             =#{source})
           AND (o.id LIKE #{term} ESCAPE '!' OR o.product_title LIKE #{term} ESCAPE '!'
             OR c.name LIKE #{term} ESCAPE '!' OR c.club_no LIKE #{term} ESCAPE '!'
             OR o.player_name LIKE #{term} ESCAPE '!' OR o.boss_name LIKE #{term} ESCAPE '!')
        """;
    @Select("SELECT COUNT(*) " + ORDERS)
    long orderCount(Filter filter);
    @Select("""
        SELECT o.club_id,c.name club_name,c.club_no,o.id order_id,o.product_title,o.game_name,o.service_type,
          o.boss_name,o.player_name,o.status,o.refund_status,o.amount,o.created_at,o.paid_at,
        """ + RevenueSql.SOURCE + " AS source " + ORDERS + " ORDER BY o.created_at DESC,o.id DESC LIMIT #{size} OFFSET #{offset}")
    List<OrderRow> orders(Filter filter);

    // The payment proof and every member's linked wallet entry must already be booked.
    String MEMBER_BOOKED = """
        (EXISTS (SELECT 1 FROM order_member m WHERE m.order_id=o.id)
         AND NOT EXISTS (SELECT 1 FROM order_member m
           LEFT JOIN income_entry i ON i.id=m.settlement_id AND i.order_id=m.order_id AND i.player_id=m.player_id
           LEFT JOIN wallet_income w ON w.income_id=i.id AND w.order_id=m.order_id AND w.player_id=m.player_id
           WHERE m.order_id=o.id AND (w.income_id IS NULL OR w.amount<>i.amount OR w.fund_mode='simulation' OR w.club_id<>o.club_id))
         AND (SELECT COUNT(*) FROM wallet_income w WHERE w.order_id=o.id)=(SELECT COUNT(*) FROM order_member m WHERE m.order_id=o.id)
         AND (SELECT COALESCE(SUM(w.amount),0) FROM wallet_income w WHERE w.order_id=o.id)=o.earnings)
        """;
    // A missing or inconsistent historical partner rate stays unpriced.
    String REVENUE = """
        FROM (SELECT income.*,
          GREATEST(COALESCE(club_receivable,0)-club_settled,0) club_unsettled,
          CASE WHEN self_operated=TRUE THEN '自营订单无需合作俱乐部结算'
               WHEN club_settled>0 AND (refund_status IN ('pending','processing') OR (source='mini' AND virtual_allocated<club_receivable))
                   THEN '俱乐部已结算，渠道退款或到账凭证发生变化，请人工核对'
               WHEN club_settled>0 THEN '俱乐部报酬已付款'
               WHEN club_receivable IS NULL THEN '订单结算比例或金额待核对'
               WHEN club_receivable<=0 THEN '无待结俱乐部报酬'
               WHEN NOT payout_configured THEN '俱乐部缺少有效收款资料'
               WHEN refund_status IN ('pending','processing') THEN '退款处理中'
               WHEN NOT member_booked THEN '成员报酬尚未完整记账'
               WHEN source='mini' AND virtual_allocated<club_receivable
                   THEN '渠道到账净额尚未足额核验'
               ELSE NULL END settlement_block_reason
        FROM (SELECT base.*,order_net-member_cost-platform_profit club_profit,
             CASE WHEN self_operated=TRUE THEN 0 ELSE order_net-platform_profit END club_receivable
          FROM (SELECT o.club_id,c.name club_name,c.club_no,o.id order_id,o.product_title,o.finished_at,
            o.amount,o.platform_bps,o.earnings member_cost,o.self_operated,o.refund_status,
        """ + RevenueSql.NET + " AS order_net," + RevenueSql.SOURCE + " AS source, "
        + RevenueSql.PLATFORM_PROFIT + " AS platform_profit, " + MEMBER_BOOKED + " AS member_booked, "
        + RevenueSql.VIRTUAL_ALLOCATED + " AS virtual_allocated, "
        + CatalogMapper.PAYOUT_CONFIGURED + " AS payout_configured, "
        + "COALESCE((SELECT s.amount FROM club_service_settlement s WHERE s.order_id=o.id),0) AS club_settled "
        + ORDERS + " AND " + RevenueSql.COMPLETED + " AND (#{finishedBefore} IS NULL OR o.finished_at<#{finishedBefore})) base) income) revenue ";
    @Select("""
        SELECT COUNT(*) total_count,COALESCE(SUM(amount),0) amount,COALESCE(SUM(order_net),0) order_net,
          COALESCE(SUM(member_cost),0) member_cost,
          COALESCE(SUM(platform_profit),0) platform_profit,
          COALESCE(SUM(club_profit),0) club_profit,
          COALESCE(SUM(CASE WHEN self_operated=TRUE THEN platform_profit ELSE club_profit END),0) own_profit,
          COALESCE(SUM(club_receivable),0) club_receivable,
          COALESCE(SUM(club_unsettled),0) club_unsettled,COALESCE(SUM(club_settled),0) club_settled,
          COALESCE(SUM(CASE WHEN settlement_block_reason IS NULL THEN 1 ELSE 0 END),0) settlement_eligible_count,
          COALESCE(SUM(CASE WHEN settlement_block_reason IS NULL THEN club_unsettled ELSE 0 END),0) settlement_eligible_amount,
          COUNT(*)-COUNT(platform_profit) unpriced_count
        """ + REVENUE)
    Totals totals(Filter filter);
    @Select("SELECT revenue.*,settlement_block_reason IS NULL settlement_eligible " + REVENUE
        + " ORDER BY finished_at DESC,order_id DESC LIMIT #{size} OFFSET #{offset}")
    List<RevenueRow> revenue(Filter filter);

    @Select("SELECT revenue.*,settlement_block_reason IS NULL settlement_eligible " + REVENUE + " LIMIT 1")
    RevenueRow settlementCandidate(Filter filter);

    @Select("SELECT "+CatalogMapper.PAYOUT_CONFIGURED+" FROM operating_club WHERE id=#{clubId} FOR UPDATE")
    Boolean lockPayoutConfigured(String clubId);
}
