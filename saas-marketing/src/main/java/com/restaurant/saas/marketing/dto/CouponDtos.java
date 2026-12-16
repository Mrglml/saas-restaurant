package com.restaurant.saas.marketing.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 券模板 / 券实例 / 券包 / 发券接口出入参。 */
public class CouponDtos {

    @Data
    public static class CouponTemplateReq {
        private String name;
        private String scopeType;
        private Long scopeId;
        private JsonNode ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private Integer quotaTotal;
        private String description;
    }

    @Data
    public static class GrantRequest {
        private Long templateId;
        private List<Long> memberIds;
        private Boolean all;
        private String bizNo;
        private String channel;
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
    public static class GrantBatchVO {
        private List<Long> successIds = new ArrayList<>();
        private List<Long> skippedIds = new ArrayList<>();
        private List<FailedItem> failed = new ArrayList<>();
    }

    @Data
    public static class TransferReq {
        private Long toMemberId;
    }

    @Data
    public static class PackGrantReq {
        private Long memberId;
        private String bizNo;
    }
}
