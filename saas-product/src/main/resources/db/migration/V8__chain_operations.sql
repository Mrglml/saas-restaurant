CREATE TABLE prod_selection (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 kind VARCHAR(12) NOT NULL,
 name VARCHAR(48) NOT NULL,
 selected_ids TEXT NOT NULL,
 operator_id BIGINT NOT NULL,
 updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 UNIQUE KEY uk_name(tenant_id,kind,name)
);
CREATE TABLE prod_release_job (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 operator_id BIGINT NOT NULL,
 title VARCHAR(64) NOT NULL,
 request_key VARCHAR(64) NOT NULL,
 config TEXT NOT NULL,
 state VARCHAR(16) NOT NULL,
 run_at BIGINT NOT NULL,
 created_at BIGINT NOT NULL,
 finished_at BIGINT,
 reversed_by BIGINT,
 added INT NOT NULL DEFAULT 0,
 changed INT NOT NULL DEFAULT 0,
 kept INT NOT NULL DEFAULT 0,
 reason VARCHAR(255) NOT NULL DEFAULT '',
 UNIQUE KEY uk_request(tenant_id,request_key),
 KEY ix_tenant(tenant_id,id),
 KEY ix_due(state,run_at)
);
CREATE TABLE prod_release_line (
 job_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 product_id BIGINT NOT NULL,
 action VARCHAR(12) NOT NULL,
 row_id BIGINT,
 old_name VARCHAR(64) NOT NULL,
 old_category VARCHAR(32) NOT NULL,
 old_hours VARCHAR(11) NOT NULL,
 old_override TINYINT NOT NULL,
 old_price DECIMAL(10,2) NOT NULL,
 old_status TINYINT NOT NULL,
 PRIMARY KEY(job_id,store_id,product_id)
);
