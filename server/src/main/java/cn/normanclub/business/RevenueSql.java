package cn.normanclub.business;

/** Shared read model. Never infer the channel from a device, the latest attempt or fund_mode. */
public final class RevenueSql {
    private RevenueSql() {}

    public static final String CREATED_RANGE = """
         AND (#{dates.fromInclusive} IS NULL OR o.created_at >= #{dates.fromInclusive})
         AND (#{dates.untilExclusive} IS NULL OR o.created_at < #{dates.untilExclusive})
        """;
    public static final String FINISHED_RANGE = """
         AND (#{dates.fromInclusive} IS NULL OR o.finished_at >= #{dates.fromInclusive})
         AND (#{dates.untilExclusive} IS NULL OR o.finished_at < #{dates.untilExclusive})
        """;

    // Left join for unpaid orders and old income rows. Only the actual, matched capture has a source.
    public static final String PAYMENT = """
         LEFT JOIN payment_attempt p ON p.id=o.payment_id AND p.order_id=o.id AND p.user_id=o.boss_id
          AND p.amount=o.amount AND p.status='paid' AND p.currency='CNY'
          AND p.merchant_id IS NOT NULL AND p.transaction_id IS NOT NULL AND o.paid_at IS NOT NULL
        """;
    public static final String SOURCE = """
        CASE WHEN p.channel='wechat_virtual' THEN 'mini'
             WHEN p.channel IN ('wechat','wechat_h5','wechat_native') THEN 'h5'
             ELSE 'unknown' END
        """;
    public static final String NET = """
        GREATEST(o.amount-CASE WHEN o.refund_status='refunded' THEN COALESCE(o.refund_amount,0) ELSE 0 END,0)
        """;
    public static final String COMPLETED = """
         o.status='completed' AND o.finished_at IS NOT NULL AND
        """ + SOURCE + " <> 'unknown' ";

    public static final String PLATFORM_COMMISSION = "FLOOR((" + NET + ") * 0.0001 * o.platform_bps)";

    // The contractual split excludes channel costs; those are paid out of the platform's share.
    public static final String PLATFORM_PROFIT = "CASE WHEN (" + NET + ")<o.earnings THEN NULL "
        + "WHEN " + PLATFORM_COMMISSION + "<=(" + NET + ")-o.earnings THEN " + PLATFORM_COMMISSION + " ELSE NULL END";

    // Explicit fee adjustments are already withheld from the member. They are not club profit.
    private static final String MEMBER_FEE = """
        COALESCE((SELECT SUM(-fee.amount) FROM order_member fm JOIN wallet_entry fee
          ON fee.reference_id=fm.settlement_id AND fee.kind='channel_fee' AND fee.player_id=fm.player_id
          WHERE fm.order_id=o.id),0)
        """;
    public static final String CLUB_RECEIVABLE = "("+NET+")-("+PLATFORM_PROFIT+")-("+MEMBER_FEE+")";
    public static final String CLUB_PROFIT = "("+CLUB_RECEIVABLE+")-o.earnings";
    public static final String POSITIVE_PARTNER_REWARD = "(o.self_operated=FALSE AND ("+CLUB_PROFIT+")>0)";

    public static final String PAYEE_COUNT = """
        ((SELECT COUNT(*) FROM order_member m WHERE m.order_id=o.id)
          +CASE WHEN (o.referral_amount>0 OR o.referral_income_id IS NOT NULL)
            AND NOT EXISTS (SELECT 1 FROM order_member r WHERE r.order_id=o.id AND r.player_id=o.referrer_id)
            THEN 1 ELSE 0 END)
        """;

    // Every serving member and, where applicable, the referrer must be booked.
    public static final String MEMBER_BOOKED = """
        (EXISTS (SELECT 1 FROM order_member m WHERE m.order_id=o.id)
         AND NOT EXISTS (SELECT 1 FROM order_member m
           LEFT JOIN income_entry i ON i.id=m.settlement_id AND i.order_id=m.order_id AND i.player_id=m.player_id
           LEFT JOIN wallet_income w ON w.income_id=i.id AND w.order_id=m.order_id AND w.player_id=m.player_id
           WHERE m.order_id=o.id AND (w.income_id IS NULL OR w.amount<>i.amount OR w.fund_mode='simulation' OR w.club_id<>o.club_id))
         AND ((o.referral_amount=0 AND o.referral_income_id IS NULL) OR EXISTS (
           SELECT 1 FROM income_entry ri JOIN wallet_income rw ON rw.income_id=ri.id
           WHERE ri.id=o.referral_income_id AND ri.order_id=o.id AND ri.player_id=o.referrer_id
             AND rw.order_id=o.id AND rw.player_id=o.referrer_id AND rw.club_id=o.club_id
             AND rw.fund_mode<>'simulation' AND rw.amount=ri.amount AND ri.amount>=o.referral_amount))
         AND (SELECT COUNT(*) FROM wallet_income w WHERE w.order_id=o.id)=
        """ + PAYEE_COUNT + """
         AND (SELECT COALESCE(SUM(w.amount),0) FROM wallet_income w WHERE w.order_id=o.id)=o.earnings)
        """;

    public static final String VIRTUAL_ALLOCATED = """
        (SELECT COALESCE(SUM(a.amount),0) FROM wechat_virtual_settlement_allocation a
         JOIN wechat_virtual_settlement_receipt v ON v.id=a.receipt_id
         JOIN wechat_virtual_payment_context ctx ON ctx.offer_id=v.offer_id AND ctx.app_id=v.app_id
         WHERE a.order_id=o.id AND ctx.payment_id=o.payment_id AND v.allocated>=a.amount AND v.amount>=a.amount AND v.paid_at<=o.paid_at
          AND v.settled_at<=#{now} AND a.released_at<=#{now}
          AND NOT EXISTS (SELECT 1 FROM wechat_virtual_recharge r WHERE r.id=v.source_id
            AND (r.cash_refund_id IS NOT NULL OR r.status NOT IN ('paid','credited') OR r.channel_order_id IS NULL
              OR UPPER(r.channel_order_id)<>v.reference))
          AND NOT EXISTS (SELECT 1 FROM wechat_coin_wallet_recharge r WHERE r.id=v.source_id
            AND (r.cash_refund_id IS NOT NULL OR r.status<>'paid' OR r.channel_order_id IS NULL
              OR UPPER(r.channel_order_id)<>v.reference)))
        """;

    /** Self-operated settlement is internal bookkeeping from a verified order payment and
     * booked member earnings. Only external disbursements require reserved channel receipts. */
    public static final String AUTO_SETTLEMENT_READY = "(o.self_operated=TRUE AND ("+CLUB_RECEIVABLE+") IS NOT NULL "
        + "AND o.refund_status NOT IN ('pending','processing') AND "+MEMBER_BOOKED+")";
    public static final String CLUB_SETTLED = "CASE WHEN "+AUTO_SETTLEMENT_READY+" THEN ("+CLUB_RECEIVABLE+") "
        + "WHEN o.self_operated=TRUE THEN 0 ELSE COALESCE((SELECT s.amount FROM club_service_settlement s WHERE s.order_id=o.id),0) END";
}
