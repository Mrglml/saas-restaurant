package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mem_balance_log")
public class MemBalanceLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long memberId;
    private String bizType;
    private String bizNo;
    private BigDecimal balanceDelta;
    private BigDecimal balanceAfter;
    private String remark;
    private LocalDateTime createdAt;
}
