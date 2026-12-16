-- Never reprice an old partner order using today's operating_club terms.
-- Self-operated orders have no separate partner commission.
ALTER TABLE club_order ADD COLUMN platform_bps INT;
ALTER TABLE club_order ADD CONSTRAINT ck_order_platform_bps CHECK (platform_bps BETWEEN 0 AND 10000);
