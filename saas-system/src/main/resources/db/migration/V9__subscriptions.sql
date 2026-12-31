CREATE TABLE sys_operator (
 tenant_id BIGINT PRIMARY KEY,
 user_id BIGINT NOT NULL UNIQUE
);
CREATE TABLE sys_plan (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 name VARCHAR(48) NOT NULL UNIQUE,
 price DECIMAL(12,2) NOT NULL,
 ai INT NOT NULL,
 finance INT NOT NULL,
 enabled INT NOT NULL DEFAULT 1
);
CREATE TABLE sys_subscription (
 tenant_id BIGINT PRIMARY KEY,
 plan_id BIGINT,
 ends DATE NOT NULL,
 revision BIGINT NOT NULL
);
CREATE TABLE sys_contract (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 plan_id BIGINT NOT NULL,
 months INT NOT NULL,
 amount DECIMAL(14,2) NOT NULL,
 state VARCHAR(16) NOT NULL,
 revision BIGINT NOT NULL,
 requester BIGINT NOT NULL,
 actor BIGINT,
 receipt VARCHAR(64) UNIQUE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 handled_at TIMESTAMP NULL,
 ends DATE,
 KEY ix_contract (tenant_id,state,id)
);
