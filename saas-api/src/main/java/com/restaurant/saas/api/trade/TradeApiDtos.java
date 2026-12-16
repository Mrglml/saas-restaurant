package com.restaurant.saas.api.trade;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** saas-trade 内部接口契约（/internal/trade/**）。 */
public class TradeApiDtos {

    @Data
    public static class PaidReq {
        private String payNo;
        private BigDecimal amount;
    }

    @Data
    public static class PaidResp {
        private Boolean changed;
        private String orderNo;
        private String status;
    }

    @Data
    public static class RedeemCodeCreateReq {
        private Long tenantId;
        private String bizType;
        private String bizNo;
        private Long memberId;
        private Long storeId;
        private LocalDateTime expireTime;
    }

    @Data
    public static class RedeemCodeVO {
        private Long id;
        private String code;
        private LocalDateTime expireTime;
    }
}
