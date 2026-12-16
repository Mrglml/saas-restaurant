package com.restaurant.saas.member.dto;

import lombok.Data;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 会员规则接口出入参。 */
public class RuleDtos {

    @Data
    public static class RuleItem {
        private String ruleKey;
        private String ruleValue;
    }

    @Data
    public static class SetRulesReq {
        private String scopeType;
        private Long scopeId;
        private List<RuleItem> items;
    }

    @Data
    public static class RuleItemVO {
        private String value;
        private String source;
        private Integer version;

        public RuleItemVO() {}
        public RuleItemVO(String value, String source, Integer version) {
            this.value = value;
            this.source = source;
            this.version = version;
        }
    }

    @Data
    public static class EffectiveVO {
        private Long storeId;
        private Map<String, RuleItemVO> rules = new LinkedHashMap<>();
    }

    @Data
    public static class ForcePushVO {
        private Integer removedOverrides;
        private Integer version;

        public ForcePushVO() {}
        public ForcePushVO(Integer removedOverrides, Integer version) {
            this.removedOverrides = removedOverrides;
            this.version = version;
        }
    }

    @Data
    public static class RawRuleVO {
        private Long id;
        private String scopeType;
        private Long scopeId;
        private String ruleKey;
        private String ruleValue;
        private Integer version;
        private java.time.LocalDateTime updatedAt;
    }

    @Data
    public static class SetResultItem {
        private String ruleKey;
        private String ruleValue;
        private Integer version;
    }

    @Data
    public static class SetResultVO {
        private String scopeType;
        private Long scopeId;
        private List<SetResultItem> items = new ArrayList<>();
    }
}
