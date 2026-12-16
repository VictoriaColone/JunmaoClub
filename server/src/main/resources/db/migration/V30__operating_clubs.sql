CREATE TABLE operating_club (
    id VARCHAR(48) PRIMARY KEY,
    name VARCHAR(60) NOT NULL,
    reserved_name VARCHAR(60) UNIQUE,
    owner_id VARCHAR(48) UNIQUE,
    receipt_hash CHAR(64) UNIQUE,
    merchant_id VARCHAR(32),
    platform_bps INT,
    CONSTRAINT ck_club_bps CHECK (platform_bps BETWEEN 0 AND 10000),
    status VARCHAR(16) NOT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    CONSTRAINT ck_club_status CHECK (status IN ('pending','rejected','active','paused','removed')),
    CONSTRAINT ck_official_open CHECK (id <> 'official' OR status = 'active')
);
INSERT INTO operating_club(id,name,reserved_name,status,created_at,updated_at) VALUES ('official','君茂电竞','君茂电竞','active',0,0);

ALTER TABLE staff_account ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
ALTER TABLE product ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
ALTER TABLE club_order ADD COLUMN club_name VARCHAR(60) NOT NULL DEFAULT '君茂电竞';
ALTER TABLE club_order ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
ALTER TABLE qualification_application ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
-- A player may be certified for the same game in several clubs.
ALTER TABLE service_qualification ADD COLUMN club_id VARCHAR(48) NOT NULL DEFAULT 'official';
CREATE INDEX ix_qualification_player ON service_qualification(player_id,club_id);
ALTER TABLE service_qualification DROP PRIMARY KEY;
ALTER TABLE service_qualification ADD PRIMARY KEY(club_id,player_id,service_type,game_id);
ALTER TABLE service_qualification ADD CONSTRAINT fk_qualification_club FOREIGN KEY(club_id) REFERENCES operating_club(id);

CREATE TABLE club_member_setting (
    club_id VARCHAR(48) NOT NULL,
    player_id VARCHAR(48) NOT NULL,
    available BOOLEAN NOT NULL DEFAULT FALSE,
    commission_bps INT NOT NULL DEFAULT 2000,
    PRIMARY KEY(club_id,player_id),
    FOREIGN KEY(club_id) REFERENCES operating_club(id),
    FOREIGN KEY(player_id) REFERENCES service_profile(id),
    CONSTRAINT ck_member_bps CHECK (commission_bps BETWEEN 0 AND 10000)
);

CREATE INDEX ix_staff_club ON staff_account(club_id,role);
CREATE INDEX ix_product_club ON product(club_id,active,created_at);
CREATE INDEX ix_order_club ON club_order(club_id,status,created_at);
CREATE INDEX ix_application_club ON qualification_application(club_id,status,created_at);

ALTER TABLE staff_account ADD CONSTRAINT fk_staff_club FOREIGN KEY(club_id) REFERENCES operating_club(id);
ALTER TABLE product ADD CONSTRAINT fk_product_club FOREIGN KEY(club_id) REFERENCES operating_club(id);
ALTER TABLE club_order ADD CONSTRAINT fk_order_club FOREIGN KEY(club_id) REFERENCES operating_club(id);
ALTER TABLE qualification_application ADD CONSTRAINT fk_application_club FOREIGN KEY(club_id) REFERENCES operating_club(id);
