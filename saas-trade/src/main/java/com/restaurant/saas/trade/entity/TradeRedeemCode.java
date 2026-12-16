package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("trade_redeem_code")
public class TradeRedeemCode {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String code;
    private String bizType;
    private String bizNo;
    private Long storeId;
    private Long memberId;
    private String status;
    private Long verifyStoreId;
    private Long verifyBy;
    private LocalDateTime verifyTime;
    private LocalDateTime expireTime;
    private LocalDateTime createdAt;
}
