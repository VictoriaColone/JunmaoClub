package cn.normanclub.business;

/** Shared read model. Never infer the channel from a device, the latest attempt or fund_mode. */
public final class RevenueSql {
    private RevenueSql() {}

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
        + "WHEN o.self_operated=TRUE THEN (" + NET + ")-o.earnings "
        + "WHEN " + PLATFORM_COMMISSION + "<=(" + NET + ")-o.earnings THEN " + PLATFORM_COMMISSION + " ELSE NULL END";

    public static final String CLUB_PROFIT = "("+NET+")-o.earnings-("+PLATFORM_PROFIT+")";
    public static final String CLUB_RECEIVABLE = "CASE WHEN o.self_operated=TRUE THEN 0 ELSE ("+NET+")-("+PLATFORM_PROFIT+") END";
    public static final String POSITIVE_PARTNER_REWARD = "(o.self_operated=FALSE AND ("+CLUB_PROFIT+")>0)";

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
}
