package com.restaurant.saas.trade.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class TradeRefundRequest {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String orderNo;
    private String requestId;
    private String previousStatus;
    private BigDecimal paid;
    private BigDecimal amount;
    private BigDecimal cumulative;
    private String reason;
    private String refundNo;
    private String state;
    private LocalDateTime updatedAt;

    public boolean full() { return cumulative.compareTo(paid) == 0; }
    public String finalStatus() { return full() ? "REFUNDED" : previousStatus; }
}
