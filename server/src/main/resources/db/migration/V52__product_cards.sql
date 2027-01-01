-- Keep the former descriptions as initial labels only. A club may rename them per product.
ALTER TABLE product ADD COLUMN play_category VARCHAR(16) NOT NULL DEFAULT '综合';
ALTER TABLE product ADD COLUMN cover_key VARCHAR(64);
UPDATE product SET play_category = CASE WHEN service_type = 'hourly' THEN '时长组队' ELSE '任务护航' END;
CREATE INDEX ix_product_play_category ON product(club_id, active, game_id, play_category);

-- Popularity is derived from orders, never written by sellers.
CREATE INDEX ix_order_product_paid ON club_order(product_id, club_id, paid_at, status, refund_status, refund_amount, amount, copies);

-- Keep image bytes out of catalog pages, order locks and staff lists.
CREATE TABLE product_cover (
    product_id VARCHAR(48) PRIMARY KEY,
    jpeg MEDIUMBLOB NOT NULL,
    FOREIGN KEY (product_id) REFERENCES product(id) ON DELETE CASCADE
);
