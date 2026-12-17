-- One daily XPay instruction per mini-program and offer. Independent of member withdrawals.
CREATE TABLE wechat_virtual_withdrawal (
    withdraw_no VARCHAR(32) PRIMARY KEY,
    app_id VARCHAR(32) NOT NULL,
    offer_id VARCHAR(64) NOT NULL,
    business_day DATE NOT NULL,
    amount_fen BIGINT NOT NULL,
    state VARCHAR(16) NOT NULL,
    wx_withdraw_no VARCHAR(128),
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    next_check_at BIGINT,
    CONSTRAINT uq_xpay_withdraw_day UNIQUE (app_id, offer_id, business_day),
    CONSTRAINT uq_xpay_withdraw_reference UNIQUE (app_id, offer_id, wx_withdraw_no),
    CONSTRAINT ck_xpay_withdraw_state CHECK (
        (state='empty' AND next_check_at IS NULL AND wx_withdraw_no IS NULL)
        OR (state='submitted' AND next_check_at IS NOT NULL AND wx_withdraw_no IS NULL)
        OR (state='processing' AND next_check_at IS NOT NULL AND wx_withdraw_no IS NOT NULL)
        OR (state='succeeded' AND next_check_at IS NULL AND wx_withdraw_no IS NOT NULL)
        OR (state='failed' AND next_check_at IS NULL AND wx_withdraw_no IS NOT NULL)
    ),
    CONSTRAINT ck_xpay_withdraw_money CHECK ((state='empty' AND amount_fen=0) OR (state<>'empty' AND amount_fen>0))
);
CREATE INDEX ix_xpay_withdraw_check ON wechat_virtual_withdrawal (app_id, offer_id, next_check_at);
