-- V3：接口级 RBAC 权限点（sys_menu.permission）与内置角色授权
-- 兼容 H2(MODE=MySQL) 与 MySQL 8；仅标准 SQL。
-- 权限点命名：<模块>:<资源>:<动作>；`*` 由登录聚合对 CHAIN_ADMIN 直接授予。

INSERT INTO sys_menu (id, parent_id, name, type, path, component, permission, icon, sort) VALUES
 (17, 1, '菜单列表', 'BUTTON', '', '', 'system:menu:list', '', 10),
 (18, 2, '品牌维护', 'BUTTON', '', '', 'org:brand:write', '', 11),
 (19, 2, '门店维护', 'BUTTON', '', '', 'org:store:write', '', 12),
 (20, 3, '会员维护', 'BUTTON', '', '', 'member:member:write', '', 11),
 (21, 3, '等级查看', 'BUTTON', '', '', 'member:level:list', '', 12),
 (22, 3, '等级维护', 'BUTTON', '', '', 'member:level:write', '', 13),
 (23, 3, '规则查看', 'BUTTON', '', '', 'member:rule:list', '', 14),
 (24, 3, '规则覆盖', 'BUTTON', '', '', 'member:rule:write', '', 15),
 (25, 3, '规则强制下发', 'BUTTON', '', '', 'member:rule:push', '', 16),
 (26, 3, '标签查看', 'BUTTON', '', '', 'member:tag:list', '', 17),
 (27, 3, '标签维护', 'BUTTON', '', '', 'member:tag:write', '', 18),
 (28, 3, '分群查看', 'BUTTON', '', '', 'member:segment:list', '', 19),
 (29, 3, '分群维护', 'BUTTON', '', '', 'member:segment:write', '', 20),
 (30, 3, '会员签到', 'BUTTON', '', '', 'member:signin:write', '', 21),
 (31, 4, '分类查看', 'BUTTON', '', '', 'product:category:list', '', 11),
 (32, 4, '分类维护', 'BUTTON', '', '', 'product:category:write', '', 12),
 (33, 4, '商品维护', 'BUTTON', '', '', 'product:product:write', '', 13),
 (34, 4, '门店商品查看', 'BUTTON', '', '', 'product:store:list', '', 14),
 (35, 4, '门店商品维护', 'BUTTON', '', '', 'product:store:write', '', 15),
 (36, 4, 'AI 点餐助手', 'BUTTON', '', '', 'product:ai:use', '', 16),
 (37, 5, '活动维护', 'BUTTON', '', '', 'marketing:activity:write', '', 11),
 (38, 5, '券查看', 'BUTTON', '', '', 'marketing:coupon:list', '', 12),
 (39, 5, '券维护', 'BUTTON', '', '', 'marketing:coupon:write', '', 13),
 (40, 5, '发券操作', 'BUTTON', '', '', 'marketing:coupon:grant', '', 14),
 (41, 5, '精准营销查看', 'BUTTON', '', '', 'marketing:campaign:list', '', 15),
 (42, 5, '精准营销执行', 'BUTTON', '', '', 'marketing:campaign:execute', '', 16),
 (43, 5, 'AI 营销助手', 'BUTTON', '', '', 'marketing:ai:use', '', 17),
 (44, 5, '积分商城查看', 'BUTTON', '', '', 'marketing:points:list', '', 18),
 (45, 5, '积分商城维护', 'BUTTON', '', '', 'marketing:points:write', '', 19),
 (46, 5, '发奖规则查看', 'BUTTON', '', '', 'marketing:reward:list', '', 20),
 (47, 5, '发奖规则维护', 'BUTTON', '', '', 'marketing:reward:write', '', 21),
 (48, 5, '秒杀查看', 'BUTTON', '', '', 'marketing:seckill:list', '', 22),
 (49, 5, '秒杀维护', 'BUTTON', '', '', 'marketing:seckill:write', '', 23),
 (50, 5, '拼团查看', 'BUTTON', '', '', 'marketing:groupbuy:list', '', 24),
 (51, 5, '拼团维护', 'BUTTON', '', '', 'marketing:groupbuy:write', '', 25),
 (52, 5, '充值优惠查看', 'BUTTON', '', '', 'marketing:topup:list', '', 26),
 (53, 5, '充值优惠维护', 'BUTTON', '', '', 'marketing:topup:write', '', 27),
 (54, 5, '营销报表查看', 'BUTTON', '', '', 'marketing:stats:list', '', 28),
 (55, 6, '交易报表查看', 'BUTTON', '', '', 'trade:stats:read', '', 11),
 (56, 6, '试算', 'BUTTON', '', '', 'trade:calculate:use', '', 12),
 (57, 6, '订单维护', 'BUTTON', '', '', 'trade:order:write', '', 13),
 (58, 6, '订单退款', 'BUTTON', '', '', 'trade:order:refund', '', 14),
 (59, 6, '核销码核销', 'BUTTON', '', '', 'trade:order:verify', '', 15),
 (60, 6, '购物车查看', 'BUTTON', '', '', 'trade:cart:list', '', 16),
 (61, 6, '购物车操作', 'BUTTON', '', '', 'trade:cart:write', '', 17),
 (62, 6, '支付单查看', 'BUTTON', '', '', 'pay:payment:list', '', 18),
 (63, 6, '支付/回调', 'BUTTON', '', '', 'pay:payment:write', '', 19),
 (64, 6, '支付退款', 'BUTTON', '', '', 'pay:payment:refund', '', 20),
 (65, 1, '操作日志查看', 'BUTTON', '', '', 'infra:operlog:list', '', 20),
 (66, 1, '登录日志查看', 'BUTTON', '', '', 'infra:loginlog:list', '', 21),
 (67, 5, '精准营销维护', 'BUTTON', '', '', 'marketing:campaign:write', '', 29);

-- BRAND_ADMIN（role 2）：除 system:*、infra:*、org:brand:write 外全部读写权限
DELETE FROM sys_role_menu WHERE tenant_id = 1 AND role_id = 2 AND menu_id IN (7, 8, 9);
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
SELECT 1, 2, id FROM sys_menu WHERE id IN
 (19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30,
  31, 32, 33, 34, 35, 36,
  37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54,
  55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 67);

-- STORE_MANAGER（role 3）：本店范围读写；会员/标签/分群只读，规则可覆盖本店
INSERT INTO sys_role_menu (tenant_id, role_id, menu_id)
SELECT 1, 3, id FROM sys_menu WHERE id IN
 (11, 13, 21, 23, 24, 26, 28, 30,
  31, 34, 35, 36,
  37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 48, 49, 50, 51, 52, 53, 54,
  55, 56, 57, 58, 59, 60, 61, 62, 63, 64, 67);
