-- 演示种子：门店店员（STORE_CLERK）角色与账号
-- 仅本店数据范围，只读订单 + 核销码核销，不参与任何配置（商品/会员/营销/组织均不可写）
INSERT INTO sys_role (id, tenant_id, code, name, data_scope, brand_id) VALUES
 (4,1,'STORE_CLERK','门店店员','STORE',0);

INSERT INTO sys_user (id, tenant_id, username, password_hash, display_name) VALUES
 (6,1,'store_clerk_101','<BCrypt>','小吴（西湖店店员）');

INSERT INTO sys_user_role (tenant_id, user_id, role_id) VALUES (1,6,4);

INSERT INTO sys_user_store (tenant_id, user_id, store_id) VALUES (1,6,101);

INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
 SELECT 1, 4, id FROM sys_menu WHERE permission IN ('trade:order:list','trade:order:verify');
