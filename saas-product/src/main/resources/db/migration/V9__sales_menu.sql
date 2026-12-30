CREATE TABLE prod_sales_menu (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 name VARCHAR(60) NOT NULL,
 config TEXT NOT NULL,
 priority INT NOT NULL,
 enabled TINYINT NOT NULL DEFAULT 0,
 version INT NOT NULL DEFAULT 1,
 operator_id BIGINT NOT NULL,
 updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
 UNIQUE KEY uk_menu_name(tenant_id,name),
 KEY ix_menu_active(tenant_id,enabled,priority)
);
CREATE TABLE prod_menu_history (
 id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 menu_id BIGINT NOT NULL,
 version INT NOT NULL,
 config TEXT NOT NULL,
 operator_id BIGINT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE KEY uk_menu_version(menu_id,version)
);
CREATE TABLE prod_photo (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 title VARCHAR(64) NOT NULL,
 photo MEDIUMTEXT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY ix_photo(tenant_id,id)
);
CREATE TABLE prod_price_history (
 id BIGINT AUTO_INCREMENT PRIMARY KEY,
 tenant_id BIGINT NOT NULL,
 product_id BIGINT NOT NULL,
 old_price DECIMAL(10,2) NOT NULL,
 new_price DECIMAL(10,2) NOT NULL,
 operator_id BIGINT NOT NULL,
 created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
 KEY ix_recent_price(tenant_id,id)
);
