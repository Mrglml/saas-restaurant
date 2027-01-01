package com.restaurant.saas.api.product;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** saas-product 内部接口契约（/internal/product/**）。 */
public class ProductApiDtos {

    @Data
    public static class Item {
        private List<String> choices;
        private Long productId;
        private Long skuId;
        private Integer qty;
    }

    @Data
    public static class PriceBatchReq {
        private boolean dineIn;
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
        private BigDecimal costPrice;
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
        private boolean bookingOnly;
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

    // ===================== C 端扫码点餐菜单（/internal/product/menu） =====================

    @Data
    public static class MenuRules {
        private String description;
        private List<String> tags = new ArrayList<>();
        private String start;
        private String end;
        private List<ChoiceGroup> groups = new ArrayList<>();
    }

    @Data
    public static class ChoiceGroup {
        private String name;
        private String kind;
        private boolean required;
        private boolean multiple;
        private List<Choice> choices = new ArrayList<>();
    }

    @Data
    public static class Choice {
        private String name;
        private BigDecimal extra = BigDecimal.ZERO;
        private Long productId;
        private Integer qty = 1;
        private boolean unavailable;
    }

    @Data
    public static class MenuSku {
        private Integer stock;
        private boolean independent;
        private Long skuId;
        private String name;
        private BigDecimal price;
        private Integer sort;
    }

    @Data
    public static class MenuProduct {
        private MenuRules menuRules;
        private Long productId;
        private String name;
        private String spec;
        private String unit;
        private String image;
        private Long categoryId;
        /** 门店生效价（门店改价优先；否则取起售 SKU 价/建议价） */
        private BigDecimal price;
        private Boolean memberDiscount;
        private Integer stock;
        private Boolean soldOut;
        private List<MenuSku> skus = new ArrayList<>();
    }

    @Data
    public static class MenuCategory {
        private Long id;
        private String name;
        private Integer sort;
        private List<MenuProduct> products = new ArrayList<>();
    }

    @Data
    public static class MenuVO {
        private Long storeId;
        private List<MenuCategory> categories = new ArrayList<>();
    }
}
