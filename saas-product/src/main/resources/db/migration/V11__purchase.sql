-- 采购申请不改变可用库存，验收后才按实收数量写入原有库存和流水。
CREATE TABLE prod_purchase (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    order_no VARCHAR(50) NOT NULL,
    supplier_id BIGINT NOT NULL,
    supplier_name VARCHAR(80) NOT NULL,
    state VARCHAR(16) NOT NULL,
    due_date DATE NOT NULL,
    note VARCHAR(160) NOT NULL DEFAULT '',
    actor BIGINT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewer BIGINT,
    reviewed_at DATETIME,
    closed_by BIGINT,
    closed_at DATETIME,
    reason VARCHAR(160) NOT NULL DEFAULT '',
    version INT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_po_no(tenant_id,store_id,order_no),
    KEY ix_po_status(tenant_id,store_id,state,id),
    KEY ix_po_store(tenant_id,store_id,id)
) ENGINE=InnoDB;

CREATE TABLE prod_purchase_line (
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    material_id BIGINT NOT NULL,
    material_name VARCHAR(64) NOT NULL,
    unit VARCHAR(12) NOT NULL,
    qty DECIMAL(15,3) NOT NULL,
    price DECIMAL(18,6) NOT NULL,
    received DECIMAL(15,3) NOT NULL DEFAULT 0,
    PRIMARY KEY (tenant_id,store_id,order_id,material_id),
    CHECK (qty > 0 AND price > 0 AND received BETWEEN 0 AND qty)
) ENGINE=InnoDB;

-- 一个验收批次对应同号 BUY 流水。实收行、成本、库存与批次一并提交。
CREATE TABLE prod_purchase_receipt (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    store_id BIGINT NOT NULL,
    order_id BIGINT NOT NULL,
    receipt_no VARCHAR(50) NOT NULL,
    actor BIGINT NOT NULL,
    note VARCHAR(160) NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_receipt_no(tenant_id,store_id,receipt_no),
    KEY ix_receipt_po(tenant_id,store_id,order_id)
) ENGINE=InnoDB;
