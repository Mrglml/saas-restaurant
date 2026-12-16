package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mkt_activity_item")
public class MktActivityItem {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long activityId;
    private String itemType;
    private Long itemId;
    private String refType;
    private Integer qty;
    private BigDecimal activityPrice;
    private BigDecimal discountRate;
    private Integer pointsPrice;
    private BigDecimal cashPrice;
    private Integer stockTotal;
    private Integer stockLeft;
    private Integer perLimit;
    private Integer sort;
    private LocalDateTime createdAt;
}
