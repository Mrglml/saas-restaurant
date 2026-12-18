-- 演示种子数据（dev/H2；逻辑与 docs/08 §3 一致，密码占位符由 DemoPasswordInitializer 首次启动时写成 BCrypt('123456')）

INSERT INTO sys_tenant (id, code, name, mode) VALUES
 (1,'weiduoduo','味多多餐饮连锁','CHAIN'),
 (2,'xiaochen','小陈面馆（单店）','SINGLE');

INSERT INTO sys_user (id, tenant_id, username, password_hash, display_name) VALUES
 (1,1,'chain_admin','<BCrypt>','王总（连锁管理员）'),
 (2,1,'brand_admin','<BCrypt>','李经理（品牌管理员）'),
 (3,1,'store_mgr_101','<BCrypt>','陈店长（西湖店）'),
 (4,1,'store_mgr_102','<BCrypt>','周店长（滨江店）'),
 (5,2,'boss','<BCrypt>','小陈（单店老板）');

INSERT INTO sys_role (id, tenant_id, code, name, data_scope, brand_id) VALUES
 (1,1,'CHAIN_ADMIN','连锁管理员','ALL',0),
 (2,1,'BRAND_ADMIN','品牌管理员','BRAND',1),
 (3,1,'STORE_MANAGER','门店店长','STORE',0),
 (11,2,'CHAIN_ADMIN','单店老板','ALL',0);

INSERT INTO sys_user_role (tenant_id, user_id, role_id) VALUES
 (1,1,1),(1,2,2),(1,3,3),(1,4,3),(2,5,11);

INSERT INTO sys_user_store (tenant_id, user_id, store_id) VALUES
 (1,3,101),(1,4,102);

INSERT INTO sys_menu (id, parent_id, name, type, path, component, permission, icon, sort) VALUES
 (1,0,'系统管理','DIR','/system','','','Setting',1),
 (2,0,'组织管理','DIR','/org','','','OfficeBuilding',2),
 (3,0,'会员管理','DIR','/member','','','User',3),
 (4,0,'商品管理','DIR','/product','','','Goods',4),
 (5,0,'营销管理','DIR','/marketing','','','Present',5),
 (6,0,'交易管理','DIR','/trade','','','List',6),
 (7,1,'用户管理','MENU','/system/users','system/users/index','system:user:list','User',1),
 (8,1,'角色管理','MENU','/system/roles','system/roles/index','system:role:list','Avatar',2),
 (9,1,'参数配置','MENU','/system/configs','system/configs/index','system:config:list','SetUp',3),
 (10,7,'新增用户','BUTTON','','','system:user:write','',1),
 (11,2,'品牌列表','MENU','/org/brands','org/brands/index','org:brand:list','Collection',1),
 (12,2,'门店列表','MENU','/org/stores','org/stores/index','org:store:list','Shop',2),
 (13,3,'会员列表','MENU','/member/members','member/members/index','member:member:list','UserFilled',1),
 (14,4,'商品列表','MENU','/product/products','product/products/index','product:product:list','GoodsFilled',1),
 (15,5,'活动列表','MENU','/marketing/activities','marketing/activities/index','marketing:activity:list','Promotion',1),
 (16,6,'订单列表','MENU','/trade/orders','trade/orders/index','trade:order:list','Tickets',1);

INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
 SELECT 1, 1, id FROM sys_menu;
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
 SELECT 1, 2, id FROM sys_menu WHERE id IN (1,2,3,4,5,6,7,8,9,11,12,13,14,15,16);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
 SELECT 1, 3, id FROM sys_menu WHERE id IN (2,4,5,6,12,14,15,16);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
 SELECT 2, 11, id FROM sys_menu;

INSERT INTO sys_config (tenant_id, config_key, config_value, name) VALUES
 (0,'order.close.minutes','15','订单未支付自动关闭时长（分钟）'),
 (0,'calc.member.discount.switch','true','会员折扣是否参与计价'),
 (0,'member.allow.downgrade','false','成长值不足时是否允许降级'),
 (1,'campaign.batch.size','200','精准营销每批发送人数');
