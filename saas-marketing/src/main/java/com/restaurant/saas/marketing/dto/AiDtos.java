package com.restaurant.saas.marketing.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** AI 营销活动助手接口 DTO（自然语言/语音 → 活动草案 → 创建）。 */
public class AiDtos {

    /** 草案生成请求：用户手动输入或语音转写的活动描述。 */
    @Data
    public static class ActivityAssistantReq {
        private String text;
    }

    /** 活动草案（解析 + 规则校验结果，不落库）；valid=true 时可回传 confirm 接口创建。 */
    @Data
    public static class ActivityDraftVO {
        private boolean valid;
        /** LLM / RULE / RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private String reply;
        private String error;
        private String activityType;
        private String activityTypeName;
        private String name;
        private String description;
        private String scopeType;
        private JsonNode ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private List<String> warnings = new ArrayList<>();
        private List<String> suggestions = new ArrayList<>();
    }

    /** 确认创建请求：回传草案字段，enable=true 时创建后立即启用。 */
    @Data
    public static class ActivityConfirmReq {
        private String activityType;
        private String name;
        private String description;
        private String scopeType;
        private JsonNode ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private Boolean enable;
    }

    /** 创建结果：活动 + 是否已启用（启用失败时保留草稿并给出原因）。 */
    @Data
    public static class ActivityCreateResultVO {
        private ActivityDtos.ActivityVO activity;
        private boolean enabled;
        private String enableError;
        private String reply;
    }
}
