-- ISO weekdays: bit 0 is Monday, bit 6 is Sunday. Tuesday + Thursday = 2 + 8.
ALTER TABLE operating_club ADD COLUMN withdrawal_days_mask INT NOT NULL DEFAULT 10;
ALTER TABLE operating_club ADD COLUMN freeze_days INT NOT NULL DEFAULT 7;
ALTER TABLE operating_club ADD CONSTRAINT ck_club_withdrawal_days CHECK (withdrawal_days_mask BETWEEN 1 AND 127);
ALTER TABLE operating_club ADD CONSTRAINT ck_club_freeze_days CHECK (freeze_days BETWEEN 0 AND 30);
-- Income already credited keeps its original wallet_income.release_at.
