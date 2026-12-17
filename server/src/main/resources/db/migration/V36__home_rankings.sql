CREATE TABLE home_ranking (
    kind VARCHAR(16) PRIMARY KEY,
    revision INT NOT NULL DEFAULT 0,
    first_id VARCHAR(48),
    second_id VARCHAR(48),
    third_id VARCHAR(48),
    fourth_id VARCHAR(48),
    fifth_id VARCHAR(48),
    CONSTRAINT ck_home_ranking_kind CHECK (kind IN ('products','clubs','members')),
    CONSTRAINT ck_home_ranking_revision CHECK (revision >= 0)
);
INSERT INTO home_ranking(kind) VALUES ('products'),('clubs'),('members');
