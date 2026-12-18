ALTER TABLE operating_club ADD COLUMN default_commission_bps INT NOT NULL DEFAULT 2000;
ALTER TABLE operating_club ADD COLUMN self_operated BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE operating_club ADD COLUMN bank_name VARCHAR(80);
-- Bank holder and account are encrypted with the existing account encryption key.
ALTER TABLE operating_club ADD COLUMN bank_holder VARCHAR(512);
ALTER TABLE operating_club ADD COLUMN bank_card VARCHAR(256);
ALTER TABLE operating_club ADD COLUMN wechat_qr BLOB;
ALTER TABLE operating_club ADD COLUMN alipay_qr BLOB;

UPDATE operating_club SET self_operated=TRUE WHERE id='official';
-- Existing negotiated rates and member rates are retained; initialize only the new default.
UPDATE operating_club SET default_commission_bps=platform_bps WHERE platform_bps>default_commission_bps;
ALTER TABLE operating_club ADD CONSTRAINT ck_club_default_bps CHECK (default_commission_bps BETWEEN 0 AND 10000);
ALTER TABLE operating_club ADD CONSTRAINT ck_club_platform_default_bps CHECK (platform_bps IS NULL OR platform_bps<=default_commission_bps);
ALTER TABLE operating_club ADD CONSTRAINT ck_official_self_operated CHECK (id<>'official' OR self_operated=TRUE);
ALTER TABLE operating_club ADD CONSTRAINT ck_club_bank_complete CHECK (
    (bank_name IS NULL AND bank_holder IS NULL AND bank_card IS NULL)
    OR (bank_name IS NOT NULL AND bank_holder IS NOT NULL AND bank_card IS NOT NULL)
);
