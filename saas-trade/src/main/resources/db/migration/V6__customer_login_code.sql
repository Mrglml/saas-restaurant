CREATE TABLE trade_login_code (
    tenant_id BIGINT NOT NULL,
    phone_key CHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    nonce CHAR(36) NOT NULL,
    code_mac CHAR(64) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    issued_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, phone_key),
    INDEX idx_login_code_time (issued_at)
);
