-- Replace the former standard rate. Keep all order and team snapshots intact.
ALTER TABLE operating_club ALTER COLUMN default_commission_bps SET DEFAULT 1500;
ALTER TABLE service_profile ALTER COLUMN commission_bps SET DEFAULT 1500;
ALTER TABLE club_member_setting ALTER COLUMN commission_bps SET DEFAULT 1500;
UPDATE operating_club SET default_commission_bps=1500 WHERE default_commission_bps=2000;
UPDATE service_profile SET commission_bps=1500 WHERE commission_bps=2000;
UPDATE club_member_setting SET commission_bps=1500 WHERE commission_bps=2000;

-- One-time exception confirmed for the official club's enrolled zero-rate player.
-- Do not change non-members or the same player's rates at partner clubs.
UPDATE service_profile SET commission_bps=200
WHERE commission_bps=0 AND id IN (
    SELECT player_id FROM service_qualification WHERE club_id='official'
);

-- Respect any remaining custom rates below 2%, including zero-commission partner clubs.
ALTER TABLE operating_club ADD COLUMN referral_bps INT NOT NULL DEFAULT 200;
UPDATE operating_club SET referral_bps=LEAST(200,default_commission_bps,COALESCE((
    SELECT MIN(CASE WHEN q.club_id='official' THEN p.commission_bps ELSE COALESCE(s.commission_bps,1500) END)
    FROM service_qualification q JOIN service_profile p ON p.id=q.player_id
    LEFT JOIN club_member_setting s ON s.club_id=q.club_id AND s.player_id=q.player_id
    WHERE q.club_id=operating_club.id
),200));
ALTER TABLE operating_club ADD CONSTRAINT ck_club_referral CHECK (referral_bps BETWEEN 0 AND default_commission_bps);

ALTER TABLE club_order ADD COLUMN referrer_id VARCHAR(48);
ALTER TABLE club_order ADD COLUMN referrer_name VARCHAR(60);
ALTER TABLE club_order ADD COLUMN referral_bps INT NOT NULL DEFAULT 0;
ALTER TABLE club_order ADD COLUMN referral_amount INT NOT NULL DEFAULT 0;
ALTER TABLE club_order ADD COLUMN referral_income_id VARCHAR(48);
ALTER TABLE club_order ADD CONSTRAINT ck_order_referral CHECK (
    referral_bps BETWEEN 0 AND commission_bps AND referral_amount BETWEEN 0 AND earnings
    AND ((referrer_id IS NULL AND referrer_name IS NULL AND referral_bps=0 AND referral_amount=0 AND referral_income_id IS NULL)
      OR (referrer_id IS NOT NULL AND referrer_name IS NOT NULL))
);
