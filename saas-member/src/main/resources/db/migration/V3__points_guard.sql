CREATE TABLE mem_deduction_guard (
 tenant_id BIGINT NOT NULL, biz_no VARCHAR(64) NOT NULL, member_id BIGINT NOT NULL,
 points INT NOT NULL, cancelled TINYINT NOT NULL DEFAULT 0,
 PRIMARY KEY(tenant_id,biz_no)
) ENGINE=InnoDB;
