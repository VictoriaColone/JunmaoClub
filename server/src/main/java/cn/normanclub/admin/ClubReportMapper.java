package cn.normanclub.admin;

import cn.normanclub.business.RevenueSql;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** Read-only projections. Keep contact data, payment identifiers and account settings out of reports. */
@Mapper
public interface ClubReportMapper {
    class Filter {
        public String clubId,term,source;
        public long offset;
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
        public Long platformProfit,clubProfit;
    }
    class Totals {
        public long totalCount,amount,orderNet,memberCost,platformProfit,clubProfit,unpricedCount;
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

    // Convert basis points before multiplying so integer multiplication cannot overflow.
    // A missing historical partner rate stays unpriced. Never substitute the current club agreement.
    String REVENUE = """
         FROM (SELECT base.*,
           CASE WHEN club_id='official' THEN order_net-member_cost
                ELSE FLOOR(order_net * 0.0001 * platform_bps) END platform_profit
         FROM (SELECT o.club_id,c.name club_name,c.club_no,o.id order_id,o.product_title,o.finished_at,
           o.amount,o.platform_bps,o.earnings member_cost,
        """ + RevenueSql.NET + " AS order_net," + RevenueSql.SOURCE + " AS source " + ORDERS
        + " AND " + RevenueSql.COMPLETED + ") base) income ";
    @Select("""
        SELECT COUNT(*) total_count,COALESCE(SUM(amount),0) amount,COALESCE(SUM(order_net),0) order_net,
          COALESCE(SUM(member_cost),0) member_cost,
          COALESCE(SUM(platform_profit),0) platform_profit,
          COALESCE(SUM(order_net-member_cost-platform_profit),0) club_profit,
          COUNT(*)-COUNT(platform_profit) unpriced_count
        """ + REVENUE)
    Totals totals(Filter filter);
    @Select("SELECT income.*,order_net-member_cost-platform_profit club_profit " + REVENUE
        + " ORDER BY finished_at DESC,order_id DESC LIMIT #{size} OFFSET #{offset}")
    List<RevenueRow> revenue(Filter filter);
}
