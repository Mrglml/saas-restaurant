CREATE TABLE trade_pos_tab (
 tenant_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 table_id BIGINT NOT NULL,
 revision CHAR(32) NOT NULL,
 draft TEXT NOT NULL,
 operator_id BIGINT NOT NULL,
 updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 PRIMARY KEY(tenant_id,store_id,table_id)
);
CREATE TABLE trade_kitchen_event (
 tenant_id BIGINT NOT NULL,
 order_id BIGINT NOT NULL,
 stage INT NOT NULL,
 operator_id BIGINT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(tenant_id,order_id,stage)
);
