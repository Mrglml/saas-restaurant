package com.restaurant.saas.api.system;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 登录鉴权所需的账号聚合信息（由 saas-system 内部接口返回）。 */
public class SystemUserAuthDTO implements Serializable {
    private Long userId;
    private Long tenantId;
    private String tenantCode;
    private String username;
    private String passwordHash;
    private String displayName;
    private Integer status;
    private List<String> roleCodes = new ArrayList<>();
    private String tenantMode;
    public String getTenantMode() { return tenantMode; }
    public void setTenantMode(String tenantMode) { this.tenantMode = tenantMode; }
    private String dataScope;
    private Long brandId;
    private List<Long> storeIds = new ArrayList<>();
    /** 接口级 RBAC 权限点（按角色菜单聚合；`*` 全部）。 */
    private List<String> permissions = new ArrayList<>();

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getTenantCode() { return tenantCode; }
    public void setTenantCode(String tenantCode) { this.tenantCode = tenantCode; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public List<String> getRoleCodes() { return roleCodes; }
    public void setRoleCodes(List<String> roleCodes) { this.roleCodes = roleCodes == null ? new ArrayList<>() : roleCodes; }
    public String getDataScope() { return dataScope; }
    public void setDataScope(String dataScope) { this.dataScope = dataScope; }
    public Long getBrandId() { return brandId; }
    public void setBrandId(Long brandId) { this.brandId = brandId; }
    public List<Long> getStoreIds() { return storeIds; }
    public void setStoreIds(List<Long> storeIds) { this.storeIds = storeIds == null ? new ArrayList<>() : storeIds; }
    public List<String> getPermissions() { return permissions; }
    public void setPermissions(List<String> permissions) { this.permissions = permissions == null ? new ArrayList<>() : permissions; }
}
