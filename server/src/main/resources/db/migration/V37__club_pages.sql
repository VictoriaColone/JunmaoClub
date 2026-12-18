ALTER TABLE service_profile ADD COLUMN gender VARCHAR(8) NOT NULL DEFAULT 'unknown'
    CHECK (gender IN ('unknown','male','female'));

-- Every user has one profile, including users without a service qualification.
CREATE TABLE user_follow (
    follower_id VARCHAR(48) NOT NULL,
    target_id VARCHAR(48) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (follower_id, target_id),
    FOREIGN KEY (follower_id) REFERENCES service_profile(id),
    FOREIGN KEY (target_id) REFERENCES service_profile(id),
    CONSTRAINT ck_user_follow_distinct CHECK (follower_id <> target_id)
);
CREATE INDEX ix_follow_out ON user_follow(follower_id,created_at DESC,target_id);
CREATE INDEX ix_follow_in ON user_follow(target_id,created_at DESC,follower_id);

CREATE TABLE club_banner (
    id VARCHAR(48) PRIMARY KEY,
    club_id VARCHAR(48) NOT NULL,
    position_no INT NOT NULL,
    kind VARCHAR(12) NOT NULL,
    player_id VARCHAR(48),
    cover_jpeg MEDIUMBLOB NOT NULL,
    activity_jpeg MEDIUMBLOB,
    UNIQUE (club_id,position_no),
    FOREIGN KEY (club_id) REFERENCES operating_club(id),
    FOREIGN KEY (player_id) REFERENCES service_profile(id),
    CONSTRAINT ck_banner_slot CHECK (position_no BETWEEN 1 AND 6),
    CONSTRAINT ck_banner_kind CHECK (
        (kind='activity' AND activity_jpeg IS NOT NULL AND player_id IS NULL)
        OR (kind='member' AND activity_jpeg IS NULL AND player_id IS NOT NULL)
    )
);
