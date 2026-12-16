-- Global policy for new orders only. Existing orders and their payments are unaffected.
CREATE TABLE platform_order_switches (
    id INT PRIMARY KEY,
    mini_ios_ordering_enabled BOOLEAN NOT NULL,
    revision INT NOT NULL,
    CONSTRAINT ck_order_switch_singleton CHECK (id = 1),
    CONSTRAINT ck_order_switch_revision CHECK (revision >= 0)
);
INSERT INTO platform_order_switches (id, mini_ios_ordering_enabled, revision) VALUES (1, TRUE, 0);
