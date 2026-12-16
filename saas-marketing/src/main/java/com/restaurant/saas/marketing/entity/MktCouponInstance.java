package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mkt_coupon_instance")
public class MktCouponInstance {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long activityId;
    private String code;
    private Long memberId;
    private String name;
    private String couponType;
    private BigDecimal thresholdAmount;
    private BigDecimal discountAmount;
    private BigDecimal discountRate;
    private String scopeType;
    private Long scopeId;
    private LocalDateTime validFrom;
    private LocalDateTime validTo;
    private String status;
    private String lockedOrderNo;
    private LocalDateTime lockedUntil;
    private String usedOrderNo;
    private LocalDateTime usedTime;
    private Long grantedBy;
    private String grantType;
    private Integer transferCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
