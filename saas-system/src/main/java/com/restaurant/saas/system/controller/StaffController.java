package com.restaurant.saas.system.controller;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.system.entity.SysUser;
import com.restaurant.saas.system.entity.SysRole;
import com.restaurant.saas.system.mapper.SysUserMapper;
import com.restaurant.saas.system.mapper.SysRoleMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.util.*;

@RestController
@RequestMapping("/api/system/staff")
@RequiredArgsConstructor
@RequiresPermission({"system:staff:write","system:staff:local"})
public class StaffController {
    private final JdbcTemplate db;
    private final OrgFeignClient org;
    private final SysUserMapper users;
    private final SysRoleMapper roles;

    @Data
    public static class Assignment {
        private String username;
        private String password;
        private String displayName;
        private Long roleId;
        private Set<Long> storeIds;
    }

    @Data
    public static class Profile {
        private String name;
        private Set<Long> menuIds;
        private Long brandId;
    }

    private UserContext owner() {
        UserContext ctx = UserContextHolder.require();
        if (!"ALL".equals(ctx.getDataScope()) || !ctx.getRoleCodes().contains("CHAIN_ADMIN"))
            throw new BizException(ErrorCode.FORBIDDEN,"仅商户管理员可分配角色");
        return ctx;
    }

    private UserContext operator() {
        UserContext ctx = UserContextHolder.require();
        if ("STORE".equals(ctx.getDataScope()) && ctx.getRoleCodes().contains("STORE_MANAGER")
                && !ctx.getStoreIds().isEmpty()) return ctx;
        return owner();
    }

    // 店长仅管理绑定到单个本店且仅有店员角色的员工，不能通过停用影响其他门店。
    private static final String CLERKS = " FROM sys_user u JOIN sys_user_store s ON s.user_id=u.id AND s.tenant_id=u.tenant_id "
            + "JOIN sys_user_role ur ON ur.user_id=u.id AND ur.tenant_id=u.tenant_id "
            + "JOIN sys_role r ON r.id=ur.role_id AND r.tenant_id=u.tenant_id "
            + "WHERE u.tenant_id=? AND r.code='STORE_CLERK' AND s.store_id=? "
            + "AND (SELECT count(*) FROM sys_user_store WHERE user_id=u.id)=1 "
            + "AND (SELECT count(*) FROM sys_user_role WHERE user_id=u.id)=1 ";

    @GetMapping("/local")
    public R<List<Map<String,Object>>> local(@RequestParam("storeId") Long storeId) {
        UserContext ctx = operator();
        check(ctx.getStoreIds().contains(storeId),"门店未授权");
        return R.ok(db.queryForList("SELECT u.id,u.username,u.display_name AS displayName,u.status" + CLERKS
                + "ORDER BY u.id DESC",ctx.getTenantId(),storeId));
    }

    private void check(boolean valid, String reason) {
        if (!valid) throw new BizException(ErrorCode.BAD_REQUEST,reason);
    }

    @PostMapping("/roles")
    @Transactional
    public R<Long> role(@RequestBody Profile req) {
        Long tenant = owner().getTenantId();
        check(req.name != null && !req.name.trim().isEmpty() && req.name.length() <= 64,"请填写角色名称");
        check(req.menuIds != null && !req.menuIds.isEmpty() && req.menuIds.size() <= 100,"请选择操作权限");
        SysRole role = new SysRole();
        role.setCode("CUSTOM_" + UUID.randomUUID().toString().replace("-","").substring(0,20));
        role.setName(req.name.trim());
        role.setTenantId(tenant);
        role.setDataScope("STORE");
        if (req.brandId != null) {
            check("CHAIN".equals(owner().getTenantMode()) && req.brandId > 0 &&
                    org.listStores(null,req.brandId).stream().anyMatch(store ->
                        tenant.equals(store.getTenantId()) && req.brandId.equals(store.getBrandId())),
                    "请先在本商户品牌下建立门店");
            role.setDataScope("BRAND");
            role.setBrandId(req.brandId);
        }
        roles.insert(role);
        for (Long id : req.menuIds) {
            int inserted = db.update("INSERT INTO sys_role_menu(tenant_id,role_id,menu_id) SELECT ?,?,id FROM sys_menu "
                    + "WHERE id=? AND status=1 AND (permission LIKE 'trade:%' OR permission LIKE 'product:store:%' "
                    + "OR permission IN ('org:store:list','product:ai:use','insight:ai:use','member:member:list',"
                    + "'member:rule:list','member:rule:write','pay:payment:list','pay:payment:write','pay:payment:refund'))",
                    tenant,role.getId(),id);
            check(inserted == 1,"门店角色不支持该权限");
        }
        return R.ok(role.getId());
    }

    private SysUser staff(Long id, UserContext ctx) {
        check(id != null && !id.equals(ctx.getUserId()),"不能修改自己");
        List<Long> found = db.queryForList("SELECT id FROM sys_user WHERE tenant_id=? AND id=? FOR UPDATE",
                Long.class,ctx.getTenantId(),id);
        check(!found.isEmpty(),"员工不存在");
        check(db.queryForObject("SELECT count(*) FROM sys_user_role ur JOIN sys_role r ON ur.role_id=r.id "
                + "WHERE ur.tenant_id=? AND ur.user_id=? AND (r.data_scope='ALL' OR r.code='CHAIN_ADMIN')",
                Integer.class,ctx.getTenantId(),id)==0,"不能变更管理员");
        return users.selectById(id);
    }

    @PostMapping
    @Transactional
    public R<Long> create(@RequestBody Assignment req) {
        UserContext ctx = operator();
        check(req.username != null && req.username.matches("[a-zA-Z0-9_.-]{3,48}"),"账号需为 3 至 48 位英文、数字或 ._-");
        check(req.password != null && req.password.length() >= 10 &&
                req.password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72,"密码至少 10 字符且不超过 72 字节");
        check(req.displayName != null && !req.displayName.trim().isEmpty() && req.displayName.length() <= 64,"请填写姓名");
        SysUser user = new SysUser();
        user.setTenantId(ctx.getTenantId());
        user.setUsername(req.username);
        user.setDisplayName(req.displayName.trim());
        user.setPasswordHash(new BCryptPasswordEncoder().encode(req.password));
        try {
            users.insert(user);
        } catch (org.springframework.dao.DuplicateKeyException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST,"账号已存在");
        }
        bind(user.getId(),req,ctx);
        return R.ok(user.getId());
    }

    @PutMapping("/{id}/assignment")
    @Transactional
    public R<Boolean> assign(@PathVariable("id") Long id,@RequestBody Assignment req) {
        UserContext ctx = owner();
        staff(id,ctx);
        bind(id,req,ctx);
        return R.ok(true);
    }

    private void bind(Long id, Assignment req, UserContext ctx) {
        Long tenant = ctx.getTenantId();
        if ("STORE".equals(ctx.getDataScope())) {
            check(req.storeIds != null && req.storeIds.size()==1 && ctx.getStoreIds().containsAll(req.storeIds),
                    "仅可为本店新增店员");
            List<Long> ids = db.queryForList("SELECT id FROM sys_role WHERE tenant_id=? AND code='STORE_CLERK' AND status=1",Long.class,tenant);
            check(ids.size()==1,"未配置店员角色");
            req.roleId = ids.get(0);
        }
        SysRole role = req.roleId == null ? null : roles.selectById(req.roleId);
        check(role != null && tenant.equals(role.getTenantId()) && Integer.valueOf(1).equals(role.getStatus())
                && !"CHAIN_ADMIN".equals(role.getCode()) && ("STORE".equals(role.getDataScope()) || "BRAND".equals(role.getDataScope())),"请选择本商户经营角色");
        Set<Long> allowed = new HashSet<>();
        if ("BRAND".equals(role.getDataScope())) {
            check("CHAIN".equals(ctx.getTenantMode()) && role.getBrandId()!=null && role.getBrandId()>0
                    && org.listStores(null,role.getBrandId()).stream().anyMatch(store ->
                       tenant.equals(store.getTenantId()) && role.getBrandId().equals(store.getBrandId())),
                    "品牌未关联本商户门店");
        } else {
            check(req.storeIds != null && !req.storeIds.contains(null) && !req.storeIds.isEmpty()
                    && req.storeIds.size() <= 100,"请选择 1 至 100 家门店");
            for (OrgStoreDTO store : org.listStores(new ArrayList<>(req.storeIds),null)) {
                if (tenant.equals(store.getTenantId())) allowed.add(store.getId());
            }
            check(allowed.equals(req.storeIds),"门店不在商户范围内");
        }
        db.update("DELETE FROM sys_user_role WHERE tenant_id=? AND user_id=?",tenant,id);
        db.update("DELETE FROM sys_user_store WHERE tenant_id=? AND user_id=?",tenant,id);
        db.update("INSERT INTO sys_user_role(tenant_id,user_id,role_id) VALUES(?,?,?)",tenant,id,role.getId());
        for (Long store : allowed)
            db.update("INSERT INTO sys_user_store(tenant_id,user_id,store_id) VALUES(?,?,?)",tenant,id,store);
    }

    @PutMapping("/{id}/status")
    @Transactional
    public R<Boolean> status(@PathVariable("id") Long id,@RequestParam("status") int status) {
        UserContext ctx = operator();
        staff(id,ctx);
        if ("STORE".equals(ctx.getDataScope())) {
            boolean own = ctx.getStoreIds().stream().anyMatch(store ->
                    db.queryForObject("SELECT count(*)" + CLERKS + "AND u.id=?",Integer.class,ctx.getTenantId(),store,id)==1);
            check(own,"只能管理本店店员");
        }
        check(status==0 || status==1,"账号状态无效");
        SysUser change = new SysUser();
        change.setId(id);
        change.setStatus(status);
        users.updateById(change);
        return R.ok(true);
    }
}
