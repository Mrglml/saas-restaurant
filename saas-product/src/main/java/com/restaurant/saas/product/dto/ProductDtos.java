package com.restaurant.saas.product.dto;

import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.entity.ProdSku;
import com.restaurant.saas.api.product.ProductApiDtos;
import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 商品接口出入参。 */
public class ProductDtos {

    @Data
    public static class SkuReq {
        private String name;
        private BigDecimal price;
        private Integer status;
        private Integer sort;
    }

    @Data
    public static class ProductReq {
        private String itemCode;
        private BigDecimal costPrice;
        private ProductApiDtos.MenuRules menuRules;
        private Long categoryId;
        private String name;
        private String spec;
        private String unit;
        private String image;
        private BigDecimal suggestPrice;
        private Integer joinMemberDiscount;
        private List<SkuReq> skus;
    }

    @Data
    public static class ProductDetailVO {
        private ProdProduct product;
        private List<ProdSku> skus = new ArrayList<>();
    }

    @Data
    public static class DistributeReq {
        private List<Long> storeIds;
    }

    @Data
    public static class FailedItem {
        private Long id;
        private String reason;

        public FailedItem() {}
        public FailedItem(Long id, String reason) {
            this.id = id;
            this.reason = reason;
        }
    }

    @Data
    public static class DistributeVO {
        private int created;
        private int skipped;
        private List<FailedItem> failed = new ArrayList<>();
    }

    @Data
    public static class PriceReq {
        private BigDecimal salePrice;
        private Boolean override;
    }

    @Data
    public static class StatusReq {
        private Integer status;
    }

    @Data
    public static class StoreSettings {
        private String localName;
        private String localCategory;
        private String localHours;
    }

    @Data
    public static class StoreProductVO {
        private String defaultName;
        private String localName;
        private String localCategory;
        private String localHours;
        private ProductApiDtos.MenuRules menuRules;
        private List<Variant> variants = new ArrayList<>();
        private Long productId;
        private String productName;
        private String spec;
        private String unit;
        private String image;
        private Long categoryId;
        private String source;
        private Boolean joinMemberDiscount;
        private BigDecimal suggestPrice;
        private BigDecimal salePrice;
        private Boolean priceOverride;
        private BigDecimal effectivePrice;
        private String priceSource;
        private Integer storeStatus;
        private Integer productStatus;
        private Integer stock;
    }

    @Data
    public static class Variant {
        private Integer previousStock;
        private Long productId;
        private Long skuId;
        private String name;
        private BigDecimal price;
        private BigDecimal basePrice;
        private Integer stock;
    }

    @Data
    public static class StockReq {
        private Integer stock;
    }

    @Data
    public static class StockVO {
        private Long storeId;
        private Long productId;
        private Long skuId;
        private Integer stock;
    }

    @Data
    public static class CategoryNode {
        private Long id;
        private Long parentId;
        private String name;
        private Integer sort;
        private Integer status;
        private List<CategoryNode> children = new ArrayList<>();
    }
}
