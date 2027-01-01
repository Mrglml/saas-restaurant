CREATE TABLE prod_supply_sync (
 id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_id BIGINT NOT NULL, store_id BIGINT NOT NULL, biz_no VARCHAR(64) NOT NULL,
 due_at DATETIME NOT NULL, INDEX ix_supply_retry(due_at,id)
) ENGINE=InnoDB;

-- Pre-production reset: supply now owns its schema. Back up the product DB before rollout.
DROP TABLE IF EXISTS prod_purchase_receipt,prod_purchase_line,prod_purchase,prod_recipe,
 prod_material_flow,prod_material_stock,prod_supplier,prod_material;
ALTER TABLE prod_product_store DROP COLUMN recipe_version;
