-- saas_product 结构（4 张，H2 MySQL 模式可执行；完整 MySQL DDL 以 docs/08-技术规格书.md §2.6 为准）

CREATE TABLE prod_category (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  parent_id BIGINT NOT NULL DEFAULT 0,
  name VARCHAR(64) NOT NULL,
  sort INT NOT NULL DEFAULT 0,
  status TINYINT NOT NULL DEFAULT 1,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_cat_parent ON prod_category (tenant_id, parent_id);

CREATE TABLE prod_product (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  source VARCHAR(8) NOT NULL,
  store_id BIGINT NOT NULL DEFAULT 0,
  category_id BIGINT NOT NULL DEFAULT 0,
  name VARCHAR(128) NOT NULL,
  spec VARCHAR(64) NOT NULL DEFAULT '',
  unit VARCHAR(16) NOT NULL DEFAULT '份',
  image VARCHAR(256) NOT NULL DEFAULT '',
  suggest_price DECIMAL(10,2) NOT NULL,
  join_member_discount TINYINT NOT NULL DEFAULT 1,
  status TINYINT NOT NULL DEFAULT 1,
  created_by BIGINT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT ck_prod_source CHECK (source IN ('CHAIN','STORE')),
  CONSTRAINT ck_prod_price CHECK (suggest_price >= 0)
);
CREATE INDEX idx_prod_chain ON prod_product (tenant_id, source, status);
CREATE INDEX idx_prod_store ON prod_product (tenant_id, store_id, status);

CREATE TABLE prod_sku (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  name VARCHAR(64) NOT NULL,
  price DECIMAL(10,2) NOT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  sort INT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_sku_name UNIQUE (product_id, name)
);
CREATE INDEX idx_sku_prod ON prod_sku (tenant_id, product_id);

CREATE TABLE prod_product_store (
  id BIGINT NOT NULL AUTO_INCREMENT,
  tenant_id BIGINT NOT NULL,
  store_id BIGINT NOT NULL,
  product_id BIGINT NOT NULL,
  sale_price DECIMAL(10,2) NOT NULL,
  price_override TINYINT NOT NULL DEFAULT 0,
  status TINYINT NOT NULL DEFAULT 1,
  stock INT NOT NULL DEFAULT 0,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_ps_store_product UNIQUE (store_id, product_id),
  CONSTRAINT ck_ps_override CHECK (price_override IN (0,1)),
  CONSTRAINT ck_ps_stock CHECK (stock >= 0),
  CONSTRAINT ck_ps_price CHECK (sale_price >= 0)
);
CREATE INDEX idx_ps_tenant_product ON prod_product_store (tenant_id, product_id, store_id);
