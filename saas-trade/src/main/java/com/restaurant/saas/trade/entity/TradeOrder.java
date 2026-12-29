package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("trade_order")
public class TradeOrder {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String orderNo;
    private String idempotentToken;
    private String requestHash;
    private String calcHash;
    private Long storeId;
    private Long brandId;
    private Long memberId;
    private String orderType;
    private Long activityId;
    private Long groupId;
    /** 堂食（扫码点餐）下单时的桌台快照；非堂食订单为 0 / 空串 */
    private Long tableId;
    private String tableNo;
    /** 堂食就餐人数（0 表示未填写） */
    private Integer guestCount;
    /** 顾客备注（≤200 字） */
    private String remark;
    private String status;
    private BigDecimal totalAmount;
    private BigDecimal promoAmount;
    private BigDecimal couponAmount;
    private BigDecimal pointsAmount;
    private BigDecimal payableAmount;
    private BigDecimal paidAmount;
    /** 累计已退金额（部分退款可多次，剩余可退 = paidAmount - refundedAmount） */
    private BigDecimal refundedAmount;
    private Long couponInstanceId;
    private Integer usedPoints;
    private String calcStepsJson;
    private LocalDateTime expireTime;
    private LocalDateTime paidTime;
    private LocalDateTime closedTime;
    private String closeReason;
    private Integer stockSettled;
    private Integer mqPublished;
    private Integer releaseDone;
    private Integer releaseSteps;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
