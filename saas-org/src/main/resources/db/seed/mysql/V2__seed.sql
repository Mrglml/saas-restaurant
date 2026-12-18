INSERT INTO org_brand (id, tenant_id, name) VALUES
 (1,1,'味多多'),
 (11,2,'小陈面馆');

INSERT INTO org_store (id, tenant_id, brand_id, code, name, address) VALUES
 (101,1,1,'HZ-XH','味多多·西湖店','杭州市西湖区文三路 1 号'),
 (102,1,1,'HZ-BJ','味多多·滨江店','杭州市滨江区江南大道 2 号'),
 (201,2,11,'XC-001','小陈面馆·文三店','杭州市西湖区文三路 9 号');
