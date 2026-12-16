package com.restaurant.saas.api.mq;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 配置变更广播（Topic: CFG_CHANGED）：清 Caffeine + 删 Redis 配置缓存。 */
public class CfgChangedMessage implements Serializable {
    private Long tenantId;
    private Long brandId;
    private List<Long> storeIds = new ArrayList<>();
    private String cfgType;
    private Long version;
    private Long ts;

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getBrandId() { return brandId; }
    public void setBrandId(Long brandId) { this.brandId = brandId; }
    public List<Long> getStoreIds() { return storeIds; }
    public void setStoreIds(List<Long> storeIds) { this.storeIds = storeIds == null ? new ArrayList<>() : storeIds; }
    public String getCfgType() { return cfgType; }
    public void setCfgType(String cfgType) { this.cfgType = cfgType; }
    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }
    public Long getTs() { return ts; }
    public void setTs(Long ts) { this.ts = ts; }
}
