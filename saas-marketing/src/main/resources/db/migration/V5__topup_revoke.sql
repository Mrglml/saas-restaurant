-- 充值退款冲正记录（同一退款单幂等；记录本次实际冲回的本金/赠金/赠积分/赠券数）
CREATE TABLE mkt_topup_revoke (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  pay_no VARCHAR(32) NOT NULL,
  refund_no VARCHAR(64) NOT NULL,
  principal_reversed DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  gift_amount_reversed DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  gift_points_reversed INT NOT NULL DEFAULT 0,
  revoked_coupons INT NOT NULL DEFAULT 0,
  balance_after DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_topup_revoke_refund UNIQUE (tenant_id, refund_no)
);
CREATE INDEX idx_topup_revoke_pay ON mkt_topup_revoke (tenant_id, pay_no);
