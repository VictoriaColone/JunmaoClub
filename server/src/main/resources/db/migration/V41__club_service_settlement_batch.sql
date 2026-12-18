CREATE TABLE club_service_settlement_batch (
    id VARCHAR(48) PRIMARY KEY,
    club_id VARCHAR(48) NOT NULL,
    cutoff_date CHAR(10) NOT NULL,
    request_id VARCHAR(80) NOT NULL UNIQUE,
    request_hash CHAR(64) NOT NULL,
    amount BIGINT NOT NULL,
    order_count INT NOT NULL,
    payment_reference VARCHAR(100),
    settled_by VARCHAR(48) NOT NULL,
    settled_at BIGINT NOT NULL,
    CONSTRAINT ck_club_batch_amount CHECK (amount>0),
    CONSTRAINT ck_club_batch_count CHECK (order_count BETWEEN 1 AND 100),
    FOREIGN KEY(club_id) REFERENCES operating_club(id)
);
CREATE INDEX ix_club_batch_club ON club_service_settlement_batch(club_id,settled_at);

-- Existing single-payment records keep a null batch ID and their original reference.
ALTER TABLE club_service_settlement ADD COLUMN batch_id VARCHAR(48);
ALTER TABLE club_service_settlement ADD CONSTRAINT fk_club_settlement_batch FOREIGN KEY(batch_id) REFERENCES club_service_settlement_batch(id);
ALTER TABLE club_service_settlement ADD CONSTRAINT ck_club_settlement_batch_reference CHECK (batch_id IS NULL OR payment_reference IS NULL);
CREATE INDEX ix_club_settlement_batch ON club_service_settlement(batch_id);
CREATE INDEX ix_order_club_finished ON club_order(club_id,status,finished_at);

-- Both settlement entry points reserve external payment references in the same unique namespace.
CREATE TABLE club_service_payment_reference (
    payment_reference VARCHAR(100) PRIMARY KEY,
    order_id VARCHAR(48) UNIQUE,
    batch_id VARCHAR(48) UNIQUE,
    CONSTRAINT ck_club_payment_reference_target CHECK (
        (order_id IS NOT NULL AND batch_id IS NULL) OR (order_id IS NULL AND batch_id IS NOT NULL)
    ),
    FOREIGN KEY(order_id) REFERENCES club_service_settlement(order_id),
    FOREIGN KEY(batch_id) REFERENCES club_service_settlement_batch(id)
);
INSERT INTO club_service_payment_reference(payment_reference,order_id)
SELECT payment_reference,order_id FROM club_service_settlement WHERE payment_reference IS NOT NULL;
