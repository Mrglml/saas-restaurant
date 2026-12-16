package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mkt_activity_sku")
public class MktActivitySku {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long activityId;
    private Long productId;
    private Long skuId;
    private BigDecimal activityPrice;
    private Integer stockTotal;
    private Integer stockLeft;
    private Integer perLimit;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
