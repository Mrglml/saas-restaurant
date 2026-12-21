-- 部分退款：累计已退金额（剩余可退 = paid_amount - refunded_amount）
ALTER TABLE trade_order ADD COLUMN refunded_amount DECIMAL(12,2) NOT NULL DEFAULT 0;

-- 购物车（门店 + 会员维度；同商品同规格合并数量）
CREATE TABLE trade_cart_item (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  sku_id BIGINT NOT NULL DEFAULT 0,
  qty INT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_cart_item ON trade_cart_item (tenant_id, store_id, member_id, product_id, sku_id);
CREATE INDEX idx_cart_member ON trade_cart_item (tenant_id, member_id, store_id);
