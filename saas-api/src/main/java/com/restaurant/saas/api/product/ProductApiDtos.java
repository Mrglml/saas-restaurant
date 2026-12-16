package com.restaurant.saas.api.product;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** saas-product 内部接口契约（/internal/product/**）。 */
public class ProductApiDtos {

    @Data
    public static class Item {
        private Long productId;
        private Long skuId;
        private Integer qty;
    }

    @Data
    public static class PriceBatchReq {
        private Long tenantId;
        private Long storeId;
        private List<Item> items;
    }

    @Data
    public static class PriceItem {
        private Long productId;
        private Long skuId;
        private Integer qty;
        private Boolean saleable;
        private BigDecimal effectivePrice;
        private String priceSource;
        private Boolean joinMemberDiscount;
        private String reason;
        private String productName;
        private String spec;
        private String unit;
        private Long categoryId;
    }

    @Data
    public static class StockOpReq {
        private Long tenantId;
        private Long storeId;
        private String bizNo;
        private List<Item> items;
    }

    @Data
    public static class Failed {
        private Long id;
        private String reason;
    }

    @Data
    public static class StockOpResult {
        private Boolean success;
        private List<Failed> failed = new ArrayList<>();
    }
}
