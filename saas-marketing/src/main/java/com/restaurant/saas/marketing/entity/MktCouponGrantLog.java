package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("mkt_coupon_grant_log")
public class MktCouponGrantLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long activityId;
    private Long memberId;
    private Long instanceId;
    private String grantType;
    private String bizNo;
    private Long operatorId;
    private LocalDateTime createdAt;
}
