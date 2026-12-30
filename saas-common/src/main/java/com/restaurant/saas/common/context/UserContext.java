package com.restaurant.saas.common.context;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 当前请求用户上下文：由网关解析 JWT 后通过请求头透传，下游过滤器重建。 */
public class UserContext implements Serializable {
    private Long userId;
    private Long tenantId;
    private String username;
    private List<String> roleCodes = new ArrayList<>();
    private Long brandId;
    private List<Long> storeIds = new ArrayList<>();
    private String tenantMode;
    public String getTenantMode() { return tenantMode; }
    public void setTenantMode(String tenantMode) { this.tenantMode = tenantMode; }
    private String dataScope;
    /** 权限点集合（登录时按角色菜单聚合；`*` 表示全部）。 */
    private List<String> permissions = new ArrayList<>();

    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public List<String> getRoleCodes() { return roleCodes; }
    public void setRoleCodes(List<String> roleCodes) { this.roleCodes = roleCodes == null ? new ArrayList<>() : roleCodes; }
    public Long getBrandId() { return brandId; }
    public void setBrandId(Long brandId) { this.brandId = brandId; }
    public List<Long> getStoreIds() { return storeIds; }
    public void setStoreIds(List<Long> storeIds) { this.storeIds = storeIds == null ? new ArrayList<>() : storeIds; }
    public String getDataScope() { return dataScope; }
    public void setDataScope(String dataScope) { this.dataScope = dataScope; }
    public List<String> getPermissions() { return permissions; }
    public void setPermissions(List<String> permissions) { this.permissions = permissions == null ? new ArrayList<>() : permissions; }
}
