-- No backfill: only an explicit, successful member acceptance creates a task.
CREATE TABLE wecom_group_task (
    id CHAR(32) PRIMARY KEY,
    order_id VARCHAR(48) NOT NULL,
    accepted_version BIGINT NOT NULL,
    accepted_at BIGINT NOT NULL,
    boss_id VARCHAR(48) NOT NULL,
    player_id VARCHAR(48) NOT NULL,
    staff_hash CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'pending',
    confirmed_at BIGINT,
    pair_hash CHAR(64),
    finished_at BIGINT,
    chat_hash CHAR(64),
    notify_state VARCHAR(16) NOT NULL DEFAULT 'pending',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt_at BIGINT NOT NULL,
    lease_until BIGINT,
    CONSTRAINT fk_group_task_order FOREIGN KEY(order_id) REFERENCES club_order(id),
    CONSTRAINT uk_group_task_accept UNIQUE(order_id,accepted_version),
    CONSTRAINT uk_group_task_chat UNIQUE(chat_hash),
    CONSTRAINT ck_group_task_status CHECK (status IN ('pending','launching','created','uncertain','expired')),
    CONSTRAINT ck_group_task_notify CHECK (notify_state IN ('pending','sending','sent','failed','uncertain','skipped')),
    CONSTRAINT ck_group_task_launch CHECK (status NOT IN ('launching','created','uncertain') OR
        (pair_hash IS NOT NULL AND confirmed_at IS NOT NULL)),
    CONSTRAINT ck_group_task_created CHECK (status <> 'created' OR (chat_hash IS NOT NULL AND finished_at IS NOT NULL))
);
CREATE INDEX ix_group_task_due ON wecom_group_task(notify_state,next_attempt_at,id);
CREATE INDEX ix_group_task_lease ON wecom_group_task(notify_state,lease_until);
CREATE INDEX ix_group_task_launch ON wecom_group_task(status,confirmed_at);
