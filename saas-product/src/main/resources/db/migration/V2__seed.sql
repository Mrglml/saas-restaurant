-- saas_product 演示种子（docs/08 §3）

INSERT INTO prod_category (id, tenant_id, parent_id, name, sort) VALUES
 (1,1,0,'招牌面食',1),
 (2,1,0,'饮品',2);

INSERT INTO prod_product (id, tenant_id, source, store_id, category_id, name, spec, unit, suggest_price, join_member_discount) VALUES
 (501,1,'CHAIN',0,1,'招牌牛肉面','大份','份',32.00,1),
 (502,1,'CHAIN',0,2,'古法酸梅汤','400ml','杯',12.00,0),
 (503,1,'STORE',101,2,'本店限定酸梅汤','400ml','杯',10.00,0);

INSERT INTO prod_product_store (tenant_id, store_id, product_id, sale_price, price_override, status, stock) VALUES
 (1,101,501,28.00,1,1,100),
 (1,102,501,32.00,0,1,80),
 (1,101,502,12.00,0,1,200),
 (1,102,502,12.00,0,1,200),
 (1,101,503,10.00,0,1,50);

ALTER TABLE prod_category ALTER COLUMN id RESTART WITH 100;
ALTER TABLE prod_product ALTER COLUMN id RESTART WITH 1000;
ALTER TABLE prod_sku ALTER COLUMN id RESTART WITH 1000;
ALTER TABLE prod_product_store ALTER COLUMN id RESTART WITH 1000;
