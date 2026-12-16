package com.restaurant.saas.marketing.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktActivitySku;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 营销活动后台接口出入参（统一活动表：除券模板外所有玩法都走这里）。 */
public class ActivityDtos {

    @Data
    public static class ItemReq {
        private String itemType;
        private Long itemId;
        private String refType;
        private Integer qty;
        private BigDecimal activityPrice;
        private BigDecimal discountRate;
        private Integer pointsPrice;
        private BigDecimal cashPrice;
        private Integer stockTotal;
        private Integer perLimit;
        private Integer sort;
    }

    @Data
    public static class SkuReq {
        private Long productId;
        private Long skuId;
        private BigDecimal activityPrice;
        private Integer stockTotal;
        private Integer perLimit;
    }

    @Data
    public static class ActivityReq {
        private String name;
        private String activityType;
        private String scopeType;
        private Long scopeId;
        private JsonNode ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private Integer priority;
        private Integer quotaTotal;
        private String description;
        private List<ItemReq> items;
        private List<SkuReq> skus;
    }

    @Data
    public static class ActivityVO {
        private Long id;
        private Long tenantId;
        private String name;
        private String activityType;
        private String scopeType;
        private Long scopeId;
        private Object ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private Integer priority;
        private Integer quotaTotal;
        private Integer quotaUsed;
        private String status;
        private String description;
        private Long createdBy;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private List<MktActivityItem> items = new ArrayList<>();
        private List<MktActivitySku> skus = new ArrayList<>();
    }

    @Data
    public static class StatusReq {
        private String status;
    }

    @Data
    public static class ItemsReq {
        private List<ItemReq> items;
    }

    @Data
    public static class SkusReq {
        private List<SkuReq> skus;
    }

    @Data
    public static class ActivityTypeVO {
        private String code;
        private String desc;
        private String category;
        private String priority;
        private Boolean implemented;
        private String ruleTemplate;
    }
}
