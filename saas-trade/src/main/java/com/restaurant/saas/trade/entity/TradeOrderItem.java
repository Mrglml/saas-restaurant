package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("trade_order_item")
public class TradeOrderItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long orderId;
    private Long productId;
    private Long skuId;
    private String productName;
    private String spec;
    private BigDecimal unitPrice;
    private BigDecimal costPrice;
    private BigDecimal promoUnitPrice;
    private BigDecimal finalUnitPrice;
    private Integer qty;
    private BigDecimal amount;
    private Integer isGift;
    private Integer joinMemberDiscount;
    private LocalDateTime createdAt;
}
