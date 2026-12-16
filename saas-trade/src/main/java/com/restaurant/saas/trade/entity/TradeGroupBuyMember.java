package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("trade_group_buy_member")
public class TradeGroupBuyMember {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long groupId;
    private Long memberId;
    private String orderNo;
    private Integer isLeader;
    private LocalDateTime createdAt;
}
