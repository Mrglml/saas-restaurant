package com.restaurant.saas.pay.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("pay_refund")
public class PayRefund {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String refundNo;
    private String requestId;
    private LocalDateTime claimUntil;
    private String payNo;
    private String bizNo;
    private BigDecimal amount;
    private String status;
    private String reason;
    private LocalDateTime refundedTime;
    private LocalDateTime createdAt;
}
