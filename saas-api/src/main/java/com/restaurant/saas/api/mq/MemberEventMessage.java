package com.restaurant.saas.api.mq;

import java.io.Serializable;

/** 会员事件（Topic: MEMBER_EVENT）：REGISTER / OPEN_CARD / JOIN_MEMBER / LEVEL_UP / INVITE_REGISTER。 */
public class MemberEventMessage implements Serializable {
    private Long tenantId;
    private Long memberId;
    private String eventType;
    private Integer levelNo;
    private Long storeId;
    private Long ts;

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getMemberId() { return memberId; }
    public void setMemberId(Long memberId) { this.memberId = memberId; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public Integer getLevelNo() { return levelNo; }
    public void setLevelNo(Integer levelNo) { this.levelNo = levelNo; }
    public Long getStoreId() { return storeId; }
    public void setStoreId(Long storeId) { this.storeId = storeId; }
    public Long getTs() { return ts; }
    public void setTs(Long ts) { this.ts = ts; }
}
