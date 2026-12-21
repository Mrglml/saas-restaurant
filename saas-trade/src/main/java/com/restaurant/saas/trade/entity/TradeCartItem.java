package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 购物车条目（trade_cart_item）：同租户/门店/会员/商品/规格唯一，数量 1~99。 */
@Data
@TableName("trade_cart_item")
public class TradeCartItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long storeId;
    private Long memberId;
    private Long productId;
    private Long skuId;
    private Integer qty;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
