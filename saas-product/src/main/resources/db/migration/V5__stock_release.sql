-- 每个订单按门店商品合并数量。已回补的商品在重试时跳过。
CREATE TABLE prod_stock_release (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    biz_no VARCHAR(64) NOT NULL,
    product_id BIGINT NOT NULL,
    qty INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, store_id, biz_no, product_id)
);
