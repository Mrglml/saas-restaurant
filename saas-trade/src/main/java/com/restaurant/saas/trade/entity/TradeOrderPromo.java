package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("trade_order_promo")
public class TradeOrderPromo {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long orderId;
    private String promoStage;
    private String promoType;
    private Long activityId;
    private Long couponInstanceId;
    private String title;
    private BigDecimal discountAmount;
    private String giftJson;
    private LocalDateTime createdAt;
}
