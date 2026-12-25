-- 扫码点餐：门店桌台（一桌一码，qr_token 即点餐二维码凭证）+ 堂食订单扩展字段

CREATE TABLE trade_dining_table (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  table_no VARCHAR(32) NOT NULL,
  name VARCHAR(64) NOT NULL DEFAULT '',
  capacity INT NOT NULL DEFAULT 4,
  qr_token VARCHAR(64) NOT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_dining_table_no UNIQUE (tenant_id, store_id, table_no),
  CONSTRAINT uk_dining_table_qr UNIQUE (tenant_id, qr_token)
);
CREATE INDEX idx_dining_table_store ON trade_dining_table (tenant_id, store_id);

-- 堂食订单快照：下单时落桌台、人数与备注，桌台后续改号/停用不影响历史订单
ALTER TABLE trade_order ADD COLUMN table_id BIGINT NOT NULL DEFAULT 0;
ALTER TABLE trade_order ADD COLUMN table_no VARCHAR(32) NOT NULL DEFAULT '';
ALTER TABLE trade_order ADD COLUMN guest_count INT NOT NULL DEFAULT 0;
ALTER TABLE trade_order ADD COLUMN remark VARCHAR(255) NOT NULL DEFAULT '';
