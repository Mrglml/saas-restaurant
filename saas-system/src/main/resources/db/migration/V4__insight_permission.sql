-- V4：新增「经营参谋」权限点（insight:ai:use），并授予品牌管理员（role 2）与门店店长（role 3）演示租户 1。
-- CHAIN_ADMIN 登录聚合时直接授予 `*`，无需单独插入角色菜单。
INSERT INTO sys_menu (id, parent_id, name, type, path, component, permission, icon, sort)
VALUES (68, 5, '经营参谋', 'BUTTON', '', '', 'insight:ai:use', '', 30);

INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES (1, 2, 68);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id) VALUES (1, 3, 68);
