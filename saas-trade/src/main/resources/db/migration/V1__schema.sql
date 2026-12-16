-- saas_trade 结构（7 张，H2 MySQL 模式可执行；完整 MySQL DDL 以 docs/08-技术规格书.md §2.8 为准）
-- JSON 列在 H2 中用 VARCHAR 承载（MySQL 侧为 JSON），仅作展示/对账快照。

CREATE TABLE trade_order (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  order_no VARCHAR(32) NOT NULL,
  idempotent_token VARCHAR(64) NOT NULL,
  request_hash VARCHAR(64) NOT NULL DEFAULT '',
  calc_hash VARCHAR(64) NOT NULL DEFAULT '',
  store_id BIGINT NOT NULL,
  brand_id BIGINT NOT NULL DEFAULT 0,
  member_id BIGINT NOT NULL DEFAULT 0,
  order_type VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
  activity_id BIGINT NOT NULL DEFAULT 0,
  group_id BIGINT NOT NULL DEFAULT 0,
  status VARCHAR(16) NOT NULL DEFAULT 'CREATED',
  total_amount DECIMAL(10,2) NOT NULL,
  promo_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  coupon_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  points_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  payable_amount DECIMAL(10,2) NOT NULL,
  paid_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  coupon_instance_id BIGINT NOT NULL DEFAULT 0,
  used_points INT NOT NULL DEFAULT 0,
  calc_steps_json VARCHAR(8000) DEFAULT NULL,
  expire_time TIMESTAMP NOT NULL,
  paid_time TIMESTAMP NULL DEFAULT NULL,
  closed_time TIMESTAMP NULL DEFAULT NULL,
  close_reason VARCHAR(32) NOT NULL DEFAULT '',
  stock_settled TINYINT NOT NULL DEFAULT 0,
  mq_published TINYINT NOT NULL DEFAULT 0,
  release_done TINYINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_order_no UNIQUE (tenant_id, order_no),
  CONSTRAINT uk_order_idem UNIQUE (tenant_id, idempotent_token),
  CONSTRAINT ck_order_status CHECK (status IN ('CREATED','PAID','COMPLETED','CLOSED','REFUNDING','REFUNDED'))
);
CREATE INDEX idx_order_store ON trade_order (tenant_id, store_id, created_at);
CREATE INDEX idx_order_member ON trade_order (tenant_id, member_id, created_at);
CREATE INDEX idx_order_expire ON trade_order (status, expire_time);

CREATE TABLE trade_order_item (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  sku_id BIGINT NOT NULL DEFAULT 0,
  product_name VARCHAR(128) NOT NULL,
  spec VARCHAR(64) NOT NULL DEFAULT '',
  unit_price DECIMAL(10,2) NOT NULL,
  promo_unit_price DECIMAL(10,2) NOT NULL,
  final_unit_price DECIMAL(10,2) NOT NULL,
  qty INT NOT NULL,
  amount DECIMAL(10,2) NOT NULL,
  is_gift TINYINT NOT NULL DEFAULT 0,
  join_member_discount TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_oitem_order ON trade_order_item (order_id);

CREATE TABLE trade_order_promo (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL,
  promo_stage VARCHAR(16) NOT NULL,
  promo_type VARCHAR(32) NOT NULL,
  activity_id BIGINT NOT NULL DEFAULT 0,
  coupon_instance_id BIGINT NOT NULL DEFAULT 0,
  title VARCHAR(128) NOT NULL DEFAULT '',
  discount_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  gift_json VARCHAR(1000) DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_opromo_order ON trade_order_promo (order_id);
CREATE INDEX idx_opromo_act ON trade_order_promo (tenant_id, activity_id);

CREATE TABLE trade_order_review (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  order_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  rating TINYINT NOT NULL,
  tags VARCHAR(128) NOT NULL DEFAULT '',
  content VARCHAR(512) NOT NULL DEFAULT '',
  status TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_review_order UNIQUE (order_id),
  CONSTRAINT ck_review_rating CHECK (rating BETWEEN 1 AND 5)
);

CREATE TABLE trade_group_buy_group (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  leader_member_id BIGINT NOT NULL,
  team_size INT NOT NULL,
  joined INT NOT NULL DEFAULT 1,
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
  expire_time TIMESTAMP NOT NULL,
  leader_order_no VARCHAR(32) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT ck_gb_status CHECK (status IN ('OPEN','SUCCESS','FAILED','EXPIRED'))
);
CREATE INDEX idx_gb_group ON trade_group_buy_group (activity_id, status);
CREATE INDEX idx_gb_leader ON trade_group_buy_group (leader_member_id);

CREATE TABLE trade_group_buy_member (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  group_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  order_no VARCHAR(32) NOT NULL,
  is_leader TINYINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_gb_member UNIQUE (group_id, member_id)
);
CREATE INDEX idx_gbm_order ON trade_group_buy_member (order_no);

CREATE TABLE trade_redeem_code (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  code VARCHAR(32) NOT NULL,
  biz_type VARCHAR(16) NOT NULL,
  biz_no VARCHAR(64) NOT NULL,
  store_id BIGINT NOT NULL DEFAULT 0,
  member_id BIGINT NOT NULL DEFAULT 0,
  status VARCHAR(16) NOT NULL DEFAULT 'UNUSED',
  verify_store_id BIGINT NOT NULL DEFAULT 0,
  verify_by BIGINT NOT NULL DEFAULT 0,
  verify_time TIMESTAMP NULL DEFAULT NULL,
  expire_time TIMESTAMP NULL DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_redeem_code UNIQUE (tenant_id, code)
);
CREATE INDEX idx_redeem_biz ON trade_redeem_code (tenant_id, biz_type, biz_no);
