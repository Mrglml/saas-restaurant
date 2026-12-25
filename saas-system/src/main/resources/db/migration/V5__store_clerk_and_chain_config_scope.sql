-- V5：配置范围收口
-- 连锁商品/商品分类属于连锁总部配置对象：收回品牌管理员的写权限（保留只读列表权限），
-- 品牌管理员不再参与连锁级配置；门店店员角色与演示账号见 db/seed/<vendor>/V6__store_clerk_seed.sql
DELETE FROM sys_role_menu
WHERE tenant_id = 1
  AND role_id IN (SELECT id FROM sys_role WHERE tenant_id = 1 AND code = 'BRAND_ADMIN')
  AND menu_id IN (SELECT id FROM sys_menu WHERE permission IN ('product:product:write', 'product:category:write'));
