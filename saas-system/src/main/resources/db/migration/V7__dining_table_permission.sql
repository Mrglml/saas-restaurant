-- V7：扫码点餐桌台管理权限点（交易中心）；授予品牌管理员（role 2）与门店店长（role 3）。
-- CHAIN_ADMIN 登录聚合直接授予 `*`，无需单独插入角色菜单；门店店员 STORE_CLERK 不参与桌台配置。
INSERT INTO sys_menu (id, parent_id, name, type, path, component, permission, icon, sort) VALUES
 (69, 6, '桌台列表', 'BUTTON', '', '', 'trade:table:list', '', 21),
 (70, 6, '桌台维护', 'BUTTON', '', '', 'trade:table:write', '', 22);

INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES (1, 2, 69);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES (1, 2, 70);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES (1, 3, 69);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES (1, 3, 70);
