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
}
