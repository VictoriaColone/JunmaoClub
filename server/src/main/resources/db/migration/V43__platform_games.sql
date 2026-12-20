-- Platform-configurable games catalog (replaces hardcoded game list while seeding built-in games).
CREATE TABLE platform_game (
    id VARCHAR(24) PRIMARY KEY,
    name VARCHAR(40) NOT NULL,
    short_code VARCHAR(8) NOT NULL DEFAULT '',
    color VARCHAR(16) NOT NULL DEFAULT '#90c6aa',
    tagline VARCHAR(120) NOT NULL DEFAULT '',
    regions VARCHAR(500) NOT NULL DEFAULT '["国服"]',
    icon_image MEDIUMBLOB,
    icon_mime VARCHAR(32),
    icon_version BIGINT NOT NULL DEFAULT 0,
    sort_order INT NOT NULL DEFAULT 100,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    CONSTRAINT uk_platform_game_name UNIQUE (name)
);

INSERT INTO platform_game (id, name, short_code, color, tagline, regions, icon_image, icon_mime, icon_version, sort_order, created_at, updated_at)
VALUES
    ('delta', '三角洲', 'D', '#90c6aa', '明确目标，默契撤离', '["国服"]', NULL, NULL, 0, 10, 0, 0),
    ('valorant', '无畏契约', 'V', '#fa6c76', '默契配合，漂亮拿下', '["国服 · 华东","国服 · 华南","国服 · 华北"]', NULL, NULL, 0, 20, 0, 0),
    ('lol', '英雄联盟', 'L', '#d7ad65', '下一局，一起翻盘', '["艾欧尼亚","峡谷之巅","黑色玫瑰"]', NULL, NULL, 0, 30, 0, 0);
