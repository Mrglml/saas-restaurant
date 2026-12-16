-- saas_marketing 结构（9 张，H2 MySQL 模式可执行；完整 MySQL DDL 以 docs/08-技术规格书.md §2.7 为准）
-- 原则：所有营销配置只落 mkt_activity（activity_type 区分玩法），其余为子表/结果资产表。

CREATE TABLE mkt_activity (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  name VARCHAR(64) NOT NULL,
  activity_type VARCHAR(32) NOT NULL,
  scope_type VARCHAR(16) NOT NULL DEFAULT 'TENANT',
  scope_id BIGINT NOT NULL DEFAULT 0,
  rule_json VARCHAR(4000) NOT NULL,
  start_time TIMESTAMP NOT NULL,
  end_time TIMESTAMP NOT NULL,
  priority INT NOT NULL DEFAULT 0,
  quota_total INT NOT NULL DEFAULT 0,
  quota_used INT NOT NULL DEFAULT 0,
  status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
  description VARCHAR(256) NOT NULL DEFAULT '',
  created_by BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT ck_act_status CHECK (status IN ('DRAFT','ENABLED','DISABLED','EXPIRED')),
  CONSTRAINT ck_act_quota CHECK (quota_total = 0 OR quota_used <= quota_total)
);
CREATE INDEX idx_act_type ON mkt_activity (tenant_id, activity_type, status);
CREATE INDEX idx_act_scope ON mkt_activity (tenant_id, scope_type, scope_id, status);
CREATE INDEX idx_act_time ON mkt_activity (tenant_id, status, start_time, end_time);

CREATE TABLE mkt_activity_item (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  item_type VARCHAR(16) NOT NULL,
  item_id BIGINT NOT NULL DEFAULT 0,
  ref_type VARCHAR(16) NOT NULL DEFAULT '',
  qty INT NOT NULL DEFAULT 1,
  activity_price DECIMAL(10,2) DEFAULT NULL,
  discount_rate DECIMAL(5,2) DEFAULT NULL,
  points_price INT NOT NULL DEFAULT 0,
  cash_price DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  stock_total INT NOT NULL DEFAULT 0,
  stock_left INT NOT NULL DEFAULT 0,
  per_limit INT NOT NULL DEFAULT 0,
  sort INT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT ck_aitem_stock CHECK (stock_left >= 0 AND (stock_total = 0 OR stock_left <= stock_total))
);
CREATE INDEX idx_aitem_act ON mkt_activity_item (activity_id);
CREATE INDEX idx_aitem_scope ON mkt_activity_item (tenant_id, item_type, item_id);

CREATE TABLE mkt_activity_sku (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  sku_id BIGINT NOT NULL DEFAULT 0,
  activity_price DECIMAL(10,2) NOT NULL,
  stock_total INT NOT NULL DEFAULT 0,
  stock_left INT NOT NULL DEFAULT 0,
  per_limit INT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_act_sku UNIQUE (activity_id, sku_id),
  CONSTRAINT ck_asku_stock CHECK (stock_left >= 0)
);
CREATE INDEX idx_asku_prod ON mkt_activity_sku (activity_id, product_id);

CREATE TABLE mkt_activity_join (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  biz_no VARCHAR(64) NOT NULL DEFAULT '',
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  coupon_instance_id BIGINT NOT NULL DEFAULT 0,
  reason VARCHAR(128) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_join_member UNIQUE (activity_id, member_id, biz_no)
);
CREATE INDEX idx_join_member ON mkt_activity_join (member_id, created_at);

CREATE TABLE mkt_coupon_instance (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  code VARCHAR(32) NOT NULL,
  member_id BIGINT NOT NULL,
  name VARCHAR(64) NOT NULL,
  coupon_type VARCHAR(16) NOT NULL,
  threshold_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  discount_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  discount_rate DECIMAL(5,2) NOT NULL DEFAULT 1.00,
  scope_type VARCHAR(16) NOT NULL DEFAULT 'TENANT',
  scope_id BIGINT NOT NULL DEFAULT 0,
  valid_from TIMESTAMP NOT NULL,
  valid_to TIMESTAMP NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'UNUSED',
  locked_order_no VARCHAR(32) DEFAULT NULL,
  locked_until TIMESTAMP DEFAULT NULL,
  used_order_no VARCHAR(32) DEFAULT NULL,
  used_time TIMESTAMP DEFAULT NULL,
  granted_by BIGINT NOT NULL DEFAULT 0,
  grant_type VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
  transfer_count TINYINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_coupon_code UNIQUE (tenant_id, code),
  CONSTRAINT ck_coupon_status CHECK (status IN ('UNUSED','LOCKED','USED','EXPIRED'))
);
CREATE INDEX idx_coupon_member ON mkt_coupon_instance (tenant_id, member_id, status);
CREATE INDEX idx_coupon_act ON mkt_coupon_instance (tenant_id, activity_id, status);
CREATE INDEX idx_coupon_locked ON mkt_coupon_instance (locked_order_no);

CREATE TABLE mkt_coupon_grant_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  instance_id BIGINT NOT NULL,
  grant_type VARCHAR(16) NOT NULL,
  biz_no VARCHAR(64) NOT NULL,
  operator_id BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_grant_biz UNIQUE (tenant_id, activity_id, member_id, biz_no)
);
CREATE INDEX idx_grant_member ON mkt_coupon_grant_log (member_id, created_at);

CREATE TABLE mkt_coupon_transfer_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  instance_id BIGINT NOT NULL,
  from_member_id BIGINT NOT NULL,
  to_member_id BIGINT NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_transfer_inst ON mkt_coupon_transfer_log (instance_id);

CREATE TABLE mkt_reward_record (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  biz_key VARCHAR(64) NOT NULL,
  biz_type VARCHAR(24) NOT NULL,
  rewards_json VARCHAR(2000) DEFAULT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',
  fail_reason VARCHAR(128) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_reward_biz UNIQUE (tenant_id, member_id, activity_id, biz_key)
);
CREATE INDEX idx_reward_member ON mkt_reward_record (member_id, created_at);

CREATE TABLE mkt_points_exchange (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  exchange_no VARCHAR(32) NOT NULL,
  member_id BIGINT NOT NULL,
  activity_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  qty INT NOT NULL DEFAULT 1,
  points_cost INT NOT NULL DEFAULT 0,
  cash_cost DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  coupon_instance_id BIGINT NOT NULL DEFAULT 0,
  redeem_code_id BIGINT NOT NULL DEFAULT 0,
  status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_exchange_no UNIQUE (tenant_id, exchange_no)
);
CREATE INDEX idx_ex_member ON mkt_points_exchange (member_id, created_at);
