package com.restaurant.saas.api.trade;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** saas-trade 内部接口契约（/internal/trade/**）。 */
public class TradeApiDtos {

    @Data
    public static class PaidReq {
        private Long tenantId;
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

    /** 订单只读摘要（AI 客服查订单工具用，内部接口 GET /internal/trade/orders/{orderNo}）。 */
    @Data
    public static class OrderItemBrief {
        private String productName;
        private String spec;
        private Integer qty;
        private BigDecimal finalUnitPrice;
        private BigDecimal amount;
    }

    @Data
    public static class OrderBrief {
        private String orderNo;
        private String orderType;
        private String status;
        private Long storeId;
        private Long memberId;
        private BigDecimal totalAmount;
        private BigDecimal promoAmount;
        private BigDecimal couponAmount;
        private BigDecimal pointsAmount;
        private BigDecimal payableAmount;
        private BigDecimal paidAmount;
        private LocalDateTime createdAt;
        private LocalDateTime paidTime;
        private LocalDateTime closedTime;
        private List<OrderItemBrief> items = new ArrayList<>();
    }
}
