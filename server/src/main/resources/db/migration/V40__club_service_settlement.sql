-- Existing orders keep the operating model that applied when they were created.
ALTER TABLE club_order ADD COLUMN self_operated BOOLEAN NOT NULL DEFAULT TRUE;
UPDATE club_order SET self_operated=FALSE WHERE club_id<>'official';
ALTER TABLE club_order ADD CONSTRAINT ck_official_order_self_operated CHECK (club_id<>'official' OR self_operated=TRUE);

-- Each eligible order is settled once, after the platform verifies actual manual payment.
CREATE TABLE club_service_settlement (
    order_id VARCHAR(48) PRIMARY KEY,
    club_id VARCHAR(48) NOT NULL,
    amount INT NOT NULL,
    payment_reference VARCHAR(100) UNIQUE,
    settled_by VARCHAR(48) NOT NULL,
    settled_at BIGINT NOT NULL,
    CONSTRAINT ck_club_service_settlement_amount CHECK (amount>0),
    FOREIGN KEY(order_id) REFERENCES club_order(id),
    FOREIGN KEY(club_id) REFERENCES operating_club(id)
);
CREATE INDEX ix_club_service_settlement_club ON club_service_settlement(club_id,settled_at);

-- Keep the member's balance and actual payout under the club that supplied the order.
-- Before this migration only official club orders could use the real wallet and withdrawals.
ALTER TABLE wallet_income ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
UPDATE wallet_income SET club_id=(SELECT o.club_id FROM club_order o WHERE o.id=wallet_income.order_id)
    WHERE EXISTS (SELECT 1 FROM club_order o WHERE o.id=wallet_income.order_id);
CREATE INDEX ix_wallet_club_player ON wallet_income(club_id,player_id,fund_mode,release_at);

ALTER TABLE withdrawal_request ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
CREATE INDEX ix_withdrawal_club_status ON withdrawal_request(club_id,status,created_at);

ALTER TABLE wallet_entry ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
UPDATE wallet_entry SET club_id=(SELECT w.club_id FROM wallet_income w WHERE w.income_id=wallet_entry.reference_id)
    WHERE EXISTS(SELECT 1 FROM wallet_income w WHERE w.income_id=wallet_entry.reference_id);
