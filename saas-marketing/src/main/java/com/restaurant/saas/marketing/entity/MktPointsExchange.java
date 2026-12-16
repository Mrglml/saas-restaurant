package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mkt_points_exchange")
public class MktPointsExchange {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String exchangeNo;
    private Long memberId;
    private Long activityId;
    private Long itemId;
    private Integer qty;
    private Integer pointsCost;
    private BigDecimal cashCost;
    private Long couponInstanceId;
    private Long redeemCodeId;
    private String status;
    private LocalDateTime createdAt;
}
