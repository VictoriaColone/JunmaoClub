-- One public card for the mini-program. Empty image_url uses the bundled Logo.
CREATE TABLE platform_share_card (
    id INT PRIMARY KEY,
    title VARCHAR(64) NOT NULL,
    image_url VARCHAR(2048) NOT NULL DEFAULT '',
    cover_image MEDIUMBLOB,
    revision INT NOT NULL DEFAULT 0,
    CONSTRAINT ck_share_card_singleton CHECK (id = 1),
    CONSTRAINT ck_share_card_revision CHECK (revision >= 0)
);
INSERT INTO platform_share_card (id, title) VALUES (1, '君茂竞技 · 好游戏，一起出发');
