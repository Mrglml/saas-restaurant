package com.restaurant.saas.api.org;

import java.io.Serializable;

/** 组织服务门店摘要（Feign 出参）。 */
public class OrgStoreDTO implements Serializable {
    private Long id;
    private Long tenantId;
    private Long brandId;
    private String code;
    private String name;
    private String address;
    private String contactPhone;
    private Integer status;
    private Integer businessStatus;
    public Integer getBusinessStatus() { return businessStatus; }
    public void setBusinessStatus(Integer value) { this.businessStatus = value; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getBrandId() { return brandId; }
    public void setBrandId(Long brandId) { this.brandId = brandId; }
    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getContactPhone() { return contactPhone; }
    public void setContactPhone(String contactPhone) { this.contactPhone = contactPhone; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
}
