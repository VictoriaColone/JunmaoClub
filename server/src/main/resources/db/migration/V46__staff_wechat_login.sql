-- Managers opt in explicitly. A consumer's login_identity never grants staff access.
ALTER TABLE staff_account ADD COLUMN wechat_subject_hash VARCHAR(64);
ALTER TABLE staff_account ADD COLUMN wechat_binding_id VARCHAR(48);
CREATE UNIQUE INDEX uk_staff_wechat_subject ON staff_account(wechat_subject_hash);

CREATE TABLE staff_wechat_request (
    ticket_hash VARCHAR(64) PRIMARY KEY,
    desktop_hash VARCHAR(64) NOT NULL,
    site_origin VARCHAR(96) NOT NULL,
    workspace VARCHAR(12) NOT NULL,
    device_label VARCHAR(64) NOT NULL,
    staff_id VARCHAR(48),
    session_hash VARCHAR(64),
    binding_id VARCHAR(48),
    subject_hash VARCHAR(64),
    state_hash VARCHAR(64),
    phone_hash VARCHAR(64),
    pairing_hash VARCHAR(64),
    phase VARCHAR(16) NOT NULL,
    expires_at BIGINT NOT NULL,
    CONSTRAINT ck_staff_wechat_workspace CHECK (workspace IN ('club','official')),
    CONSTRAINT ck_staff_wechat_phase CHECK (phase IN ('pending','scanned','approved','cancelled')),
    CONSTRAINT uk_staff_wechat_state UNIQUE(state_hash),
    CONSTRAINT uk_staff_wechat_phone UNIQUE(phone_hash)
);
CREATE INDEX ix_staff_wechat_expiry ON staff_wechat_request(expires_at);
