CREATE TABLE pay_shift (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 active TINYINT DEFAULT 1,
 opened_at DATETIME NOT NULL,
 opened_by BIGINT NOT NULL,
 closed_at DATETIME,
 closed_by BIGINT,
 sales DECIMAL(18,2),
 topups DECIMAL(18,2),
 refunds DECIMAL(18,2),
 wallet_net DECIMAL(18,2),
 counted DECIMAL(18,2),
 note VARCHAR(200) NOT NULL DEFAULT '',
 UNIQUE KEY uk_active_shift(tenant_id,store_id,active),
 KEY ix_shift_history(tenant_id,store_id,id)
);
