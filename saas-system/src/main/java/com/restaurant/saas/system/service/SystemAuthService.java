package com.restaurant.saas.system.service;

import com.restaurant.saas.common.context.UserContext;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.system.SystemUserAuthDTO;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.system.entity.SysTenant;
import com.restaurant.saas.system.entity.SysUser;
import com.restaurant.saas.system.mapper.SysTenantMapper;
import com.restaurant.saas.system.mapper.SysUserMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** 登录鉴权聚合：租户 + 账号 + 角色/数据范围 + 可管门店。 */
@Service
public class SystemAuthService {

    private final SysTenantMapper tenantMapper;
    private final SysUserMapper userMapper;

    private final SubscriptionService billing;

    public SystemAuthService(SysTenantMapper tenantMapper, SysUserMapper userMapper, SubscriptionService billing) {
        this.billing = billing;
        this.tenantMapper = tenantMapper;
        this.userMapper = userMapper;
    }

    public SystemUserAuthDTO getAuthUser(String tenantCode, String username) {
        SysTenant tenant = tenantMapper.selectOne(new LambdaQueryWrapper<SysTenant>()
                .eq(SysTenant::getCode, tenantCode).eq(SysTenant::getStatus, 1));
        if (tenant == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "租户不存在或已停用");
        }
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getTenantId, tenant.getId()).eq(SysUser::getUsername, username));
        if (user == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "账号或密码错误");
        }
        return aggregate(tenant,user);
    }

    public UserContext current(Long tenantId, Long userId) {
        SysTenant tenant = tenantMapper.selectById(tenantId);
        SysUser user = userMapper.selectById(userId);
        if (tenant == null || user == null || !tenantId.equals(user.getTenantId())
                || !Integer.valueOf(1).equals(tenant.getStatus()) || !Integer.valueOf(1).equals(user.getStatus())) {
            throw new BizException(ErrorCode.UNAUTHORIZED,"账号或租户已停用");
        }
        SystemUserAuthDTO auth = aggregate(tenant,user);
        UserContext ctx = new UserContext();
        ctx.setTenantId(tenantId);
        ctx.setUserId(userId);
        ctx.setTenantMode(tenant.getMode());
        ctx.setUsername(user.getUsername());
        ctx.setRoleCodes(auth.getRoleCodes());
        ctx.setDataScope(auth.getDataScope());
        ctx.setStoreIds(auth.getStoreIds());
        ctx.setBrandId(auth.getBrandId());
        ctx.setPermissions(auth.getPermissions());
        return ctx;
    }

    private SystemUserAuthDTO aggregate(SysTenant tenant, SysUser user) {
        SystemUserAuthDTO dto = new SystemUserAuthDTO();
        dto.setUserId(user.getId());
        dto.setTenantId(tenant.getId());
        dto.setTenantMode(tenant.getMode());
        dto.setTenantCode(tenant.getCode());
        dto.setUsername(user.getUsername());
        dto.setPasswordHash(user.getPasswordHash());
        dto.setDisplayName(user.getDisplayName());
        dto.setStatus(user.getStatus());

        List<String> roleCodes = new ArrayList<>();
        String dataScope = "STORE";
        Long brandId = 0L;
        boolean ambiguousBrand = false;
        for (SysUserMapper.RoleBrief rb : userMapper.selectRoleBriefs(tenant.getId(), user.getId())) {
            roleCodes.add(rb.getCode());
            if (rank(rb.getDataScope()) > rank(dataScope)) {
                dataScope = rb.getDataScope();
            }
            if ("BRAND".equals(rb.getDataScope())) {
                if (rb.getBrandId() == null || rb.getBrandId() <= 0 ||
                        (brandId > 0 && !brandId.equals(rb.getBrandId()))) {
                    ambiguousBrand = true;
                } else {
                    brandId = rb.getBrandId();
                }
            }
        }
        if ("BRAND".equals(dataScope) && ambiguousBrand) {
            throw new BizException(ErrorCode.FORBIDDEN, "请为账号配置唯一有效的品牌范围或使用指定门店范围");
        }
        dto.setRoleCodes(roleCodes);
        dto.setDataScope(dataScope);
        dto.setBrandId(brandId);
        dto.setStoreIds(userMapper.selectStoreIds(tenant.getId(), user.getId()));
        // 接口级 RBAC：CHAIN_ADMIN 拥有全部权限点（*），其余按角色菜单权限点聚合
        List<String> permissions = new ArrayList<>();
        if (roleCodes.contains("CHAIN_ADMIN")) {
            permissions.add("*");
        } else {
            List<String> dbPerms = userMapper.selectPermissions(tenant.getId(), user.getId());
            if (dbPerms != null) permissions.addAll(dbPerms);
            if (roleCodes.contains("STORE_MANAGER") && "STORE".equals(dataScope)
                    && !dto.getStoreIds().isEmpty()) permissions.add("system:staff:local");
        }
        billing.decorate(tenant.getId(), user.getId(), permissions);
        dto.setPermissions(permissions);
        return dto;
    }

    /** 按租户编码解析租户 ID（不校验状态，用于失败登录埋点）；不存在返回 0。 */
    public Long resolveTenantId(String tenantCode) {
        if (tenantCode == null || tenantCode.trim().isEmpty()) return 0L;
        SysTenant tenant = tenantMapper.selectOne(new LambdaQueryWrapper<SysTenant>()
                .eq(SysTenant::getCode, tenantCode.trim()));
        return tenant == null ? 0L : tenant.getId();
    }

    public void touchLoginSuccess(Long userId) {
        SysUser update = new SysUser();
        update.setId(userId);
        update.setLastLoginAt(java.time.LocalDateTime.now());
        userMapper.updateById(update);
    }

    private int rank(String scope) {
        if ("ALL".equals(scope)) return 4;
        if ("BRAND".equals(scope)) return 3;
        if ("CUSTOM".equals(scope)) return 2;
        return 1;
    }
}
