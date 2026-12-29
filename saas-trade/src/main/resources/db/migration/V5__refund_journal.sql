CREATE TABLE trade_refund_request (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  tenant_id BIGINT NOT NULL,
  order_no VARCHAR(32) NOT NULL,
  request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  previous_status VARCHAR(16) NOT NULL,
  paid DECIMAL(12,2) NOT NULL,
  amount DECIMAL(12,2) NOT NULL,
  cumulative DECIMAL(12,2) NOT NULL,
  reason VARCHAR(128) NOT NULL,
  refund_no VARCHAR(32),
  state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_order_refund (tenant_id, order_no, request_id),
  KEY idx_refund_pending (state, updated_at)
);
