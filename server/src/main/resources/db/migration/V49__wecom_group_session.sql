-- One browser-bound OAuth exchange per task opening. No raw IDs, OAuth codes or tokens.
CREATE TABLE wecom_group_session (
    state_hash CHAR(64) PRIMARY KEY,
    task_id CHAR(32) NOT NULL,
    browser_hash CHAR(64) NOT NULL,
    staff_hash CHAR(64) NOT NULL,
    token_hash CHAR(64),
    profile_hash CHAR(64),
    phase VARCHAR(12) NOT NULL,
    expires_at BIGINT NOT NULL,
    launched_at BIGINT,
    pair_hash CHAR(64),
    CONSTRAINT uk_wecom_group_token UNIQUE (token_hash),
    CONSTRAINT ck_wecom_group_phase CHECK (phase IN ('oauth','exchanging','review','launched','finished'))
);
CREATE INDEX ix_wecom_group_session_expiry ON wecom_group_session(expires_at);
