package com.restaurant.saas.api.mq;

import java.io.Serializable;
import java.math.BigDecimal;

/** 支付成功事件（Topic: PAY_SUCCESS）：member/marketing/product 各自幂等消费。 */
public class PaySuccessMessage implements Serializable {
    private Long tenantId;
    private Long storeId;
    private Long memberId;
    private String orderNo;
    private String payNo;
    private String bizType;
    private BigDecimal payableAmount;
    private Long ts;

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
    public Long getStoreId() { return storeId; }
    public void setStoreId(Long storeId) { this.storeId = storeId; }
    public Long getMemberId() { return memberId; }
    public void setMemberId(Long memberId) { this.memberId = memberId; }
    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String orderNo) { this.orderNo = orderNo; }
    public String getPayNo() { return payNo; }
    public void setPayNo(String payNo) { this.payNo = payNo; }
    public String getBizType() { return bizType; }
    public void setBizType(String bizType) { this.bizType = bizType; }
    public BigDecimal getPayableAmount() { return payableAmount; }
    public void setPayableAmount(BigDecimal payableAmount) { this.payableAmount = payableAmount; }
    public Long getTs() { return ts; }
    public void setTs(Long ts) { this.ts = ts; }
}
