ALTER TABLE prod_product
    ADD COLUMN item_code VARCHAR(48) NULL,
    ADD COLUMN cost_price DECIMAL(12,2) NULL,
    ADD COLUMN menu_rules TEXT NULL,
    MODIFY COLUMN image MEDIUMTEXT NULL,
    ADD INDEX idx_prod_code (tenant_id, item_code);

-- NULL 表示仍跟随原有商品级库存或价格，不复制原库存。
CREATE TABLE prod_store_variant (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    sku_id BIGINT NOT NULL,
    stock INT NULL,
    price DECIMAL(12,2) NULL,
    PRIMARY KEY (tenant_id,store_id,product_id,sku_id)
) ENGINE=InnoDB;

-- 记录实际扣减的库存池，后续回补不依赖可能已经修改的套餐配置。
CREATE TABLE prod_stock_booking (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    biz_no VARCHAR(64) NOT NULL,
    request_items MEDIUMTEXT NOT NULL,
    allocations MEDIUMTEXT NOT NULL,
    released TINYINT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id,store_id,biz_no)
) ENGINE=InnoDB;
