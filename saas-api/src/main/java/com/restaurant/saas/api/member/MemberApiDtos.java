package com.restaurant.saas.api.member;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** saas-member 内部接口契约（/internal/member/**）。 */
public class MemberApiDtos {

    @Data
    public static class RuleItem {
        private String value;
        private String source;
        private Integer version;
    }

    @Data
    public static class EffectiveRules {
        private Long storeId;
        private Map<String, RuleItem> rules = new LinkedHashMap<>();
    }

    @Data
    public static class MemberBrief {
        private Long id;
        private String phoneMask;
        private String name;
        private Integer tierNo;
        private Integer growth;
        private Integer points;
        private BigDecimal balance;
        private Integer status;
    }

    @Data
    public static class PointsReq {
        private Long tenantId;
        private Long memberId;
        private Integer points;
        private String bizNo;
        private String remark;
    }

    @Data
    public static class PointsResult {
        private Long memberId;
        private Integer points;
        private String bizNo;
    }

    @Data
    public static class PointsCheckResult {
        private Long memberId;
        private Integer points;
        private Boolean enough;
    }

    @Data
    public static class PointsChangeReq {
        private Long tenantId;
        private Long memberId;
        private Integer delta;
        private String bizType;
        private String bizNo;
        private String remark;
    }

    @Data
    public static class GrowthReq {
        private Long tenantId;
        private Long memberId;
        private Integer growth;
        private String bizNo;
    }

    /** 成长值变动（退款追回奖励等：delta 为负表示扣减，最低扣到 0，不降级）。 */
    @Data
    public static class GrowthChangeReq {
        private Long tenantId;
        private Long memberId;
        private Integer delta;
        private String bizNo;
        private String remark;
    }

    @Data
    public static class GrowthResult {
        private Long memberId;
        private Integer growth;
        private Integer tierNo;
        private Boolean levelUp;
    }

    /** 储值变动：amount 正数入账、负数冲回（扣减不得超过当前余额）；bizType/bizNo 幂等。 */
    @Data
    public static class BalanceReq {
        private Long tenantId;
        private Long memberId;
        private BigDecimal amount;
        private String bizType;
        private String bizNo;
        private String remark;
    }

    @Data
    public static class BalanceResult {
        private Long memberId;
        private BigDecimal balance;
    }

    /** 充值结算实际入账口径（按 payNo 查 TOPUP / TOPUP_GIFT / ACTIVITY_REWARD 流水，供退款冲正）。 */
    @Data
    public static class TopupSettlement {
        private Boolean exists;
        private Long memberId;
        private BigDecimal principal;
        private BigDecimal giftAmount;
        private Integer giftPoints;
        private BigDecimal balance;
        private Integer points;
    }

    @Data
    public static class SegmentMembers {
        private long total;
        private List<Long> memberIds = new ArrayList<>();
    }

    @Data
    public static class SegmentPreviewReq {
        private Long tenantId;
        private Long segmentId;
        private com.fasterxml.jackson.databind.JsonNode ruleJson;
    }

    @Data
    public static class SegmentPreviewResult {
        private Integer count;
        private List<Long> sample = new ArrayList<>();
    }

    /** 内部创建分群（可按 refresh=true 立即刷新成员快照，供营销 Agent 多步编排使用）。 */
    @Data
    public static class SegmentCreateReq {
        private Long tenantId;
        private Long operatorId;
        /** 操作人数据范围（ALL/BRAND/STORE/CUSTOM，缺省 ALL）：门店/自定义不可创建租户级分群 */
        private String dataScope;
        private Long brandId;
        private List<Long> storeIds;
        private String name;
        private com.fasterxml.jackson.databind.JsonNode ruleJson;
        private Boolean refresh;
    }

    @Data
    public static class SegmentCreateResult {
        private Long segmentId;
        private Integer count;
    }

    /** C 端扫码点餐手机号入会（JOIN_MEMBER 幂等：已有会员补全归属、不覆盖已有品牌/门店）。 */
    @Data
    public static class CustomerJoinReq {
        private Long tenantId;
        private Long storeId;
        private String phone;
        private String name;
    }
}
