-- saas_pay 结构（3 张，H2 MySQL 模式可执行；完整 MySQL DDL 以 docs/08-技术规格书.md §2.9 为准）

CREATE TABLE pay_payment (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  pay_no VARCHAR(32) NOT NULL,
  biz_type VARCHAR(16) NOT NULL DEFAULT 'ORDER',
  biz_no VARCHAR(64) NOT NULL,
  store_id BIGINT NOT NULL DEFAULT 0,
  member_id BIGINT NOT NULL DEFAULT 0,
  amount DECIMAL(10,2) NOT NULL,
  channel VARCHAR(16) NOT NULL DEFAULT 'MOCK',
  status VARCHAR(16) NOT NULL DEFAULT 'INIT',
  notify_time TIMESTAMP NULL DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_pay_no UNIQUE (tenant_id, pay_no),
  CONSTRAINT ck_pay_status CHECK (status IN ('INIT','SUCCESS','FAILED','CLOSED'))
);
CREATE INDEX idx_pay_biz ON pay_payment (tenant_id, biz_type, biz_no);

CREATE TABLE pay_refund (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  refund_no VARCHAR(32) NOT NULL,
  pay_no VARCHAR(32) NOT NULL,
  biz_no VARCHAR(64) NOT NULL,
  amount DECIMAL(10,2) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'INIT',
  reason VARCHAR(128) NOT NULL DEFAULT '',
  refunded_time TIMESTAMP NULL DEFAULT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_refund_no UNIQUE (tenant_id, refund_no)
);
CREATE INDEX idx_refund_pay ON pay_refund (pay_no);

CREATE TABLE pay_notify_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  pay_no VARCHAR(32) NOT NULL DEFAULT '',
  channel VARCHAR(16) NOT NULL DEFAULT 'MOCK',
  raw_body VARCHAR(1024) NOT NULL DEFAULT '',
  verified TINYINT NOT NULL DEFAULT 0,
  process_result VARCHAR(128) NOT NULL DEFAULT '',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_notify_pay ON pay_notify_log (pay_no);
