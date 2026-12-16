package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("trade_group_buy_group")
public class TradeGroupBuyGroup {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long activityId;
    private Long leaderMemberId;
    private Integer teamSize;
    private Integer joined;
    private String status;
    private LocalDateTime expireTime;
    private String leaderOrderNo;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
