package com.restaurant.saas.api.pay;

import lombok.Data;

import java.math.BigDecimal;

/** saas-pay 内部接口契约（/internal/pay/**）。 */
public class PayApiDtos {

    @Data
    public static class PaymentCreateReq {
        private Long tenantId;
        private String payNo;
        private String bizType;
        private String bizNo;
        private BigDecimal amount;
        private Long storeId;
        private Long memberId;
    }

    @Data
    public static class PaymentVO {
        private Long id;
        private String payNo;
        private String bizType;
        private String bizNo;
        private BigDecimal amount;
        private String status;
        /** 以下为查询接口补充展示字段（内部建单可忽略）。 */
        private Long tenantId;
        private Long storeId;
        private Long memberId;
        private String channel;
        private java.time.LocalDateTime notifyTime;
        private java.time.LocalDateTime createdAt;
    }

    @Data
    public static class MockPayReq {
        private Long tenantId;
        private BigDecimal amount;
    }

    @Data
    public static class RefundReq {
        private Long tenantId;
        private String payNo;
        private String bizNo;
        private BigDecimal amount;
        private String reason;
    }

    @Data
    public static class RefundVO {
        private String refundNo;
        private String status;
        private BigDecimal amount;
    }
}
