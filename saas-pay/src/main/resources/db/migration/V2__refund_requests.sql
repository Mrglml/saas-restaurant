ALTER TABLE pay_refund
  ADD COLUMN request_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  ADD COLUMN claim_until DATETIME NULL,
  ADD UNIQUE KEY uk_refund_request (tenant_id, pay_no, request_id);
-- 历史 INIT 无请求号，先保留待对账，不能假定远端未执行。
