CREATE TABLE club_follow (
    user_id VARCHAR(48) NOT NULL,
    club_id VARCHAR(48) NOT NULL,
    created_at BIGINT NOT NULL,
    PRIMARY KEY (user_id, club_id),
    FOREIGN KEY (user_id) REFERENCES club_user(id) ON DELETE CASCADE,
    FOREIGN KEY (club_id) REFERENCES operating_club(id) ON DELETE CASCADE
);

CREATE INDEX ix_product_feed ON product(active,service_type,created_at DESC,id);
