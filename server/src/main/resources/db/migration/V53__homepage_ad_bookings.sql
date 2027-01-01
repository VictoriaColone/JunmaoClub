-- Prices are CNY cents. A zero revision preserves the former manual pin until the first configuration.
CREATE TABLE home_ad_slot (
    kind VARCHAR(16) NOT NULL,
    slot_no INT NOT NULL,
    daily_price INT NOT NULL DEFAULT 0,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    revision INT NOT NULL DEFAULT 0,
    PRIMARY KEY(kind,slot_no),
    CHECK (kind IN ('products','clubs') AND slot_no BETWEEN 1 AND 5),
    CHECK (daily_price >= 0 AND (enabled=FALSE OR daily_price>0))
);
INSERT INTO home_ad_slot(kind,slot_no) VALUES
 ('products',1),('products',2),('products',3),('products',4),('products',5),
 ('clubs',1),('clubs',2),('clubs',3),('clubs',4),('clubs',5);

-- Deliberately separate from user orders, wallets, popularity, commission and XPay.
CREATE TABLE home_ad_booking (
    id VARCHAR(32) PRIMARY KEY,
    club_id VARCHAR(48) NOT NULL,
    owner_id VARCHAR(48) NOT NULL,
    request_key VARCHAR(80) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    slot_no INT NOT NULL,
    slot_revision INT NOT NULL,
    target_id VARCHAR(48) NOT NULL,
    club_name VARCHAR(60) NOT NULL,
    club_no VARCHAR(6) NOT NULL,
    title VARCHAR(120) NOT NULL,
    item_detail VARCHAR(500) NOT NULL,
    cover_key VARCHAR(64),
    material_hash CHAR(64) NOT NULL,
    daily_price INT NOT NULL,
    period_days INT NOT NULL,
    amount INT NOT NULL,
    starts_at BIGINT NOT NULL,
    bill_from BIGINT NOT NULL,
    ends_at BIGINT NOT NULL,
    expires_at BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    merchant_id VARCHAR(64) NOT NULL,
    site_origin VARCHAR(64) NOT NULL,
    code_url VARCHAR(512),
    transaction_id VARCHAR(120) UNIQUE,
    paid_at BIGINT,
    reviewer_id VARCHAR(48),
    reviewed_at BIGINT,
    reason VARCHAR(120),
    channel_refund_id VARCHAR(120) UNIQUE,
    refunded_at BIGINT,
    next_check BIGINT,
    attempts INT NOT NULL DEFAULT 0,
    sync_error BOOLEAN NOT NULL DEFAULT FALSE,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    UNIQUE (club_id,request_key),
    FOREIGN KEY (kind,slot_no) REFERENCES home_ad_slot(kind,slot_no),
    FOREIGN KEY (club_id) REFERENCES operating_club(id),
    CHECK (status IN ('unpaid','pending','approved','closed','refunding','refunded','refund_issue')),
    CHECK (starts_at <= bill_from AND bill_from < ends_at AND expires_at <= bill_from),
    CHECK (period_days BETWEEN 1 AND 15 AND ends_at - bill_from = period_days * 86400000),
    CHECK (amount > 0 AND daily_price > 0 AND amount = daily_price * period_days)
);
CREATE INDEX ix_home_ad_period ON home_ad_booking(kind,status,ends_at,starts_at);
CREATE INDEX ix_home_ad_club ON home_ad_booking(club_id,kind,created_at);
CREATE INDEX ix_home_ad_check ON home_ad_booking(next_check);
