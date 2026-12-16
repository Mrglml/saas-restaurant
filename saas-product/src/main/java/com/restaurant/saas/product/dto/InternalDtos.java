package com.restaurant.saas.product.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 内部 Feign 接口出入参（/internal/product/**，不走网关）。 */
public class InternalDtos {

    @Data
    public static class ItemReq {
        private Long productId;
        private Long skuId;
        private Integer qty;
    }

    @Data
    public static class PriceBatchReq {
        private Long tenantId;
        private Long storeId;
        private List<ItemReq> items;
    }

    @Data
    public static class PriceBatchItemVO {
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
        private List<ItemReq> items;
    }

    @Data
    public static class StockOpVO {
        private Boolean success;
        private List<ProductDtos.FailedItem> failed = new ArrayList<>();

        public StockOpVO() {}
        public StockOpVO(Boolean success, List<ProductDtos.FailedItem> failed) {
            this.success = success;
            this.failed = failed == null ? new ArrayList<>() : failed;
        }
    }
}
