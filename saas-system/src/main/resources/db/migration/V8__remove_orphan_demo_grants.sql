-- V3/V4/V7 已经在部分环境执行，保持原校验和。只清理由旧脚本写入且没有对应角色的记录。
DELETE rm FROM sys_role_menu rm
LEFT JOIN sys_role r ON r.tenant_id=rm.tenant_id AND r.id=rm.role_id
WHERE rm.tenant_id=1 AND r.id IS NULL AND (
    (rm.role_id=2 AND (rm.menu_id BETWEEN 19 AND 64 OR rm.menu_id IN (67,68,69,70)))
    OR (rm.role_id=3 AND (rm.menu_id IN (11,13,21,23,24,26,28,30,31,67,68,69,70)
        OR rm.menu_id BETWEEN 34 AND 46 OR rm.menu_id BETWEEN 48 AND 64))
);
