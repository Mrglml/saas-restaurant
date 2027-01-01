CREATE TABLE mem_event_outbox (
 id BIGINT PRIMARY KEY AUTO_INCREMENT,
 tenant_id BIGINT NOT NULL, member_id BIGINT NOT NULL,
 event_type VARCHAR(40) NOT NULL, biz_key VARCHAR(128) NOT NULL,
 payload TEXT NOT NULL, attempts INT NOT NULL DEFAULT 0,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, due_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
 sent_at DATETIME NULL, UNIQUE KEY uk_message(tenant_id,member_id,event_type,biz_key),
 INDEX ix_ready(due_at,id), INDEX ix_sent(sent_at)
) ENGINE=InnoDB;
