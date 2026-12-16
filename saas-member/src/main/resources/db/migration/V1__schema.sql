-- saas_member 结构（13 张，H2 MySQL 模式可执行；完整 MySQL DDL 以 docs/08-技术规格书.md §2.5 为准）

CREATE TABLE mem_member (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  brand_id BIGINT NOT NULL DEFAULT 0,
  phone VARCHAR(20) NOT NULL,
  phone_mask VARCHAR(20) NOT NULL DEFAULT '',
  name VARCHAR(64) NOT NULL DEFAULT '',
  nickname VARCHAR(64) NOT NULL DEFAULT '',
  gender TINYINT NOT NULL DEFAULT 0,
  tier_no TINYINT NOT NULL DEFAULT 1,
  growth INT NOT NULL DEFAULT 0,
  points INT NOT NULL DEFAULT 0,
  balance DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  register_store_id BIGINT NOT NULL DEFAULT 0,
  invite_code VARCHAR(16) NOT NULL DEFAULT '',
  inviter_id BIGINT NOT NULL DEFAULT 0,
  status TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_member_phone UNIQUE (tenant_id, phone),
  CONSTRAINT ck_member_points CHECK (points >= 0)
);
CREATE INDEX idx_member_brand ON mem_member (tenant_id, brand_id, tier_no);
CREATE INDEX idx_member_invite ON mem_member (tenant_id, invite_code);

CREATE TABLE mem_member_level (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  level_no TINYINT NOT NULL,
  name VARCHAR(32) NOT NULL,
  growth_threshold INT NOT NULL DEFAULT 0,
  benefit_discount DECIMAL(5,2) NOT NULL DEFAULT 0.00,
  icon VARCHAR(256) NOT NULL DEFAULT '',
  rights_json VARCHAR(512) DEFAULT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_level_no UNIQUE (tenant_id, level_no),
  CONSTRAINT ck_level_discount CHECK (benefit_discount >= 0 AND benefit_discount <= 1)
);

CREATE TABLE mem_member_rule (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  scope_type VARCHAR(16) NOT NULL,
  scope_id BIGINT NOT NULL,
  rule_key VARCHAR(48) NOT NULL,
  rule_value VARCHAR(64) NOT NULL,
  version INT NOT NULL DEFAULT 1,
  updated_by BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_rule_scope_key UNIQUE (tenant_id, scope_type, scope_id, rule_key),
  CONSTRAINT ck_rule_scope CHECK (scope_type IN ('TENANT','BRAND','STORE'))
);

CREATE TABLE mem_member_rule_audit (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  scope_type VARCHAR(16) NOT NULL,
  scope_id BIGINT NOT NULL,
  rule_key VARCHAR(48) NOT NULL,
  action VARCHAR(16) NOT NULL,
  old_value VARCHAR(64) DEFAULT NULL,
  new_value VARCHAR(64) DEFAULT NULL,
  removed_store_overrides INT NOT NULL DEFAULT 0,
  operator_id BIGINT NOT NULL,
  trace_id VARCHAR(64) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_audit_scope ON mem_member_rule_audit (tenant_id, scope_type, scope_id, rule_key);
CREATE INDEX idx_audit_time ON mem_member_rule_audit (tenant_id, created_at);

CREATE TABLE mem_point_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  biz_type VARCHAR(24) NOT NULL,
  biz_no VARCHAR(64) NOT NULL,
  points_delta INT NOT NULL DEFAULT 0,
  growth_delta INT NOT NULL DEFAULT 0,
  points_after INT NOT NULL DEFAULT 0,
  growth_after INT NOT NULL DEFAULT 0,
  remark VARCHAR(128) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_point_biz UNIQUE (tenant_id, biz_no, biz_type)
);
CREATE INDEX idx_point_member ON mem_point_log (member_id, created_at);

CREATE TABLE mem_balance_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  biz_type VARCHAR(24) NOT NULL,
  biz_no VARCHAR(64) NOT NULL,
  balance_delta DECIMAL(10,2) NOT NULL,
  balance_after DECIMAL(10,2) NOT NULL,
  remark VARCHAR(128) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_balance_biz UNIQUE (tenant_id, biz_no, biz_type)
);
CREATE INDEX idx_balance_member ON mem_balance_log (member_id, created_at);

CREATE TABLE mem_tag (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  name VARCHAR(32) NOT NULL,
  rule_type VARCHAR(8) NOT NULL DEFAULT 'MANUAL',
  rule_json VARCHAR(512) NOT NULL DEFAULT '',
  status TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_tag_name UNIQUE (tenant_id, name)
);

CREATE TABLE mem_member_tag (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  tag_id BIGINT NOT NULL,
  source VARCHAR(8) NOT NULL DEFAULT 'MANUAL',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_member_tag UNIQUE (member_id, tag_id)
);
CREATE INDEX idx_mt_tag ON mem_member_tag (tenant_id, tag_id);

CREATE TABLE mem_segment (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  name VARCHAR(64) NOT NULL,
  rule_json VARCHAR(2000) NOT NULL,
  member_count INT NOT NULL DEFAULT 0,
  status TINYINT NOT NULL DEFAULT 1,
  updated_by BIGINT NOT NULL DEFAULT 0,
  last_refresh_at TIMESTAMP DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_seg_tenant ON mem_segment (tenant_id, status);

CREATE TABLE mem_segment_member (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  segment_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_seg_member UNIQUE (segment_id, member_id)
);
CREATE INDEX idx_sm_member ON mem_segment_member (tenant_id, member_id);

CREATE TABLE mem_member_stats (
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  order_count INT NOT NULL DEFAULT 0,
  total_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00,
  avg_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  last_order_time TIMESTAMP DEFAULT NULL,
  last_order_store_id BIGINT NOT NULL DEFAULT 0,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (tenant_id, member_id)
);
CREATE INDEX idx_stats_last ON mem_member_stats (tenant_id, last_order_time);

CREATE TABLE mem_sign_in (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  sign_date DATE NOT NULL,
  continuous_days INT NOT NULL DEFAULT 1,
  points INT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_sign UNIQUE (member_id, sign_date)
);

CREATE TABLE mem_invite (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  inviter_member_id BIGINT NOT NULL,
  invitee_member_id BIGINT NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'REGISTERED',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_invitee UNIQUE (tenant_id, invitee_member_id)
);
CREATE INDEX idx_inviter ON mem_invite (inviter_member_id);
