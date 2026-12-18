package com.restaurant.saas.product.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** AI 智能客服（点餐推荐）接口 DTO。 */
public class AiDtos {

    @Data
    public static class OrderAssistantReq {
        private Long storeId;
        private String message;
        private List<ChatTurn> history;
    }

    @Data
    public static class ChatTurn {
        private String role;
        private String content;
    }

    @Data
    public static class OrderAssistantVO {
        private String reply;
        /** LLM / RULE / RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private Long storeId;
        private String storeName;
        private List<Recommendation> recommendations = new ArrayList<>();
        private BigDecimal totalAmount = BigDecimal.ZERO;
        private List<String> suggestions = new ArrayList<>();
    }

    @Data
    public static class Recommendation {
        private Long productId;
        private String name;
        private String spec;
        private String unit;
        private String categoryName;
        private BigDecimal unitPrice;
        private Integer qty;
        private BigDecimal subtotal;
        private Boolean joinMemberDiscount;
        private String reason;
    }
}
