CREATE TABLE mkt_coupon_guard (
 tenant_id BIGINT NOT NULL, instance_id BIGINT NOT NULL, order_no VARCHAR(64) NOT NULL,
 cancelled TINYINT NOT NULL DEFAULT 0, PRIMARY KEY(tenant_id,instance_id,order_no)
) ENGINE=InnoDB;
