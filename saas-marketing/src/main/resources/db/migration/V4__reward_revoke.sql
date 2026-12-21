-- 退款追回活动奖励记录（按订单退款比例追回积分/成长值，唯一键幂等）
CREATE TABLE mkt_reward_revoke (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  member_id BIGINT NOT NULL,
  reward_record_id BIGINT NOT NULL,
  order_no VARCHAR(64) NOT NULL,
  refund_no VARCHAR(64) NOT NULL,
  biz_no VARCHAR(160) NOT NULL,
  refund_amount DECIMAL(12,2) NOT NULL DEFAULT 0,
  points_revoked INT NOT NULL DEFAULT 0,
  growth_revoked INT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE UNIQUE INDEX uk_reward_revoke_biz ON mkt_reward_revoke (tenant_id, biz_no, reward_record_id);
CREATE INDEX idx_reward_revoke_order ON mkt_reward_revoke (tenant_id, order_no);
