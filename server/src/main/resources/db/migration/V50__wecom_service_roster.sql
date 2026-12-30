-- One roster and one durable rotation cursor for the self-operated official club only.
CREATE TABLE wecom_service_staff (
    id CHAR(32) PRIMARY KEY,
    seq BIGINT NOT NULL AUTO_INCREMENT UNIQUE,
    name VARCHAR(32) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    user_key VARCHAR(64) NOT NULL UNIQUE,
    online BOOLEAN NOT NULL DEFAULT FALSE,
    version BIGINT NOT NULL DEFAULT 1,
    epoch BIGINT NOT NULL DEFAULT 1,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    CONSTRAINT ck_wecom_staff_revision CHECK (epoch>0 AND version>=epoch)
);
CREATE INDEX ix_wecom_staff_online ON wecom_service_staff(online,seq);

CREATE TABLE wecom_service_rotation (
    id INT PRIMARY KEY,
    last_seq BIGINT NOT NULL,
    CONSTRAINT ck_wecom_rotation CHECK (id=1 AND last_seq>=0)
);
INSERT INTO wecom_service_rotation(id,last_seq) VALUES(1,0);

-- Retain historical references even if the recipient is removed from the roster.
ALTER TABLE wecom_group_task ADD COLUMN app_hash CHAR(64);
ALTER TABLE wecom_group_task ADD COLUMN roster_id CHAR(32);
ALTER TABLE wecom_group_task ADD COLUMN staff_epoch BIGINT;
ALTER TABLE wecom_group_task ADD COLUMN fallback_route BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE wecom_group_task ADD CONSTRAINT ck_wecom_assignment CHECK (
    (roster_id IS NULL AND staff_epoch IS NULL) OR
    (roster_id IS NOT NULL AND staff_epoch IS NOT NULL AND staff_epoch>0 AND app_hash IS NOT NULL)
);
CREATE INDEX ix_wecom_reassign ON wecom_group_task(status,roster_id,staff_epoch,next_attempt_at);

-- A previous fixed recipient cannot be inferred from a hash. Never re-send old cards.
UPDATE wecom_group_task SET status='expired',
    notify_state=CASE WHEN notify_state='pending' THEN 'skipped'
                      WHEN notify_state='sending' THEN 'uncertain' ELSE notify_state END
    WHERE status='pending';
UPDATE wecom_group_task SET status='uncertain' WHERE status='launching';
DELETE FROM wecom_group_session;
