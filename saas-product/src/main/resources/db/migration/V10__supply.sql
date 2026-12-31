CREATE TABLE prod_material (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 name VARCHAR(64) NOT NULL,
 unit VARCHAR(12) NOT NULL,
 UNIQUE KEY uk_material(tenant_id,name,unit)
);
CREATE TABLE prod_supplier (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 name VARCHAR(80) NOT NULL,
 contact VARCHAR(80) NOT NULL DEFAULT '',
 enabled INT NOT NULL DEFAULT 1,
 UNIQUE KEY uk_supplier(tenant_id,name)
);
CREATE TABLE prod_material_stock (
 tenant_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 material_id BIGINT NOT NULL,
 qty DECIMAL(18,3) NOT NULL DEFAULT 0,
 avg_cost DECIMAL(18,6) NULL,
 minimum DECIMAL(18,3) NOT NULL DEFAULT 0,
 revision BIGINT NOT NULL DEFAULT 0,
 PRIMARY KEY(tenant_id,store_id,material_id),
 CHECK(qty>=0)
);
CREATE TABLE prod_material_flow (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 material_id BIGINT NOT NULL,
 kind VARCHAR(16) NOT NULL,
 ref_no VARCHAR(64) NOT NULL,
 delta DECIMAL(18,3) NOT NULL,
 after_qty DECIMAL(18,3) NOT NULL,
 unit_cost DECIMAL(18,6) NOT NULL,
 supplier_id BIGINT,
 peer_id BIGINT,
 actor BIGINT,
 note VARCHAR(160) NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_material_flow(tenant_id,store_id,kind,ref_no,material_id),
 KEY ix_store_flow(tenant_id,store_id,id)
);
CREATE TABLE prod_recipe (
 tenant_id BIGINT NOT NULL,
 store_id BIGINT NOT NULL,
 product_id BIGINT NOT NULL,
 material_id BIGINT NOT NULL,
 usage_qty DECIMAL(15,3) NOT NULL,
 PRIMARY KEY(tenant_id,store_id,product_id,material_id)
);
ALTER TABLE prod_product_store ADD COLUMN recipe_version BIGINT NOT NULL DEFAULT 0;
