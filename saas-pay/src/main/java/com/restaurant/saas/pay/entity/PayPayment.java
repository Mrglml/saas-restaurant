package com.restaurant.saas.pay.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("pay_payment")
public class PayPayment {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String payNo;
    private String bizType;
    private String bizNo;
    private Long storeId;
    private Long memberId;
    private BigDecimal amount;
    private String channel;
    private String status;
    private LocalDateTime notifyTime;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
