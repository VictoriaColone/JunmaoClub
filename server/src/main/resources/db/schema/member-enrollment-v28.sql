CREATE TABLE member_enrollment (
    player_id VARCHAR(48) PRIMARY KEY,
    nickname_key CHAR(64) NOT NULL UNIQUE,
    phone_cipher VARCHAR(512),
    FOREIGN KEY (player_id) REFERENCES service_profile(id)
);
CREATE TABLE member_voice (
    player_id VARCHAR(48) PRIMARY KEY,
    clip MEDIUMBLOB NOT NULL,
    duration_ms INTEGER NOT NULL,
    FOREIGN KEY (player_id) REFERENCES service_profile(id)
);
ALTER TABLE club_order ADD COLUMN game_account_enc VARCHAR(512);
