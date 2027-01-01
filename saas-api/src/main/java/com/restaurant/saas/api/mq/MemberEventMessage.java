package com.restaurant.saas.api.mq;

import java.io.Serializable;

/** 会员事件（Topic: MEMBER_EVENT）：REGISTER / OPEN_CARD / JOIN_MEMBER / LEVEL_UP / INVITE_REGISTER。 */
public class MemberEventMessage implements Serializable {
    private String traceId;
    public String getTraceId(){return traceId;}
    public void setTraceId(String value){this.traceId=value;}
    private Long tenantId;
    private Long memberId;
    private String eventType;
    private Integer levelNo;
    private Long storeId;
    private Long ts;
    /** 幂等业务键（同一事件对同一会员只发一次奖，如 REG-1003 / SIGN-1003-20261217）。 */
    private String bizKey;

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
    public String getBizKey() { return bizKey; }
    public void setBizKey(String bizKey) { this.bizKey = bizKey; }
}
