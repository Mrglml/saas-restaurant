package com.restaurant.saas.member.dto;

import lombok.Data;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 内部 Feign 接口出入参（/internal/member/**，不走网关）。 */
public class InternalDtos {

    @Data
    public static class InternalRegisterReq {
        private Long tenantId;
        private String phone;
        private String name;
        private String nickname;
        private Long registerStoreId;
        /** 事件场景：REGISTER（默认）/ OPEN_CARD / JOIN_MEMBER。 */
        private String eventType;
    }

    /** 积分扣减/释放/新增/退回共用；points 始终为正数。 */
    @Data
    public static class InternalPointsReq {
        private Long tenantId;
        private Long memberId;
        private Integer points;
        private String bizNo;
        private String remark;
    }

    /** 通用积分变动（带 bizType，积分商城 EXCHANGE 等场景使用；delta 可正可负）。 */
    @Data
    public static class PointsChangeReq {
        private Long tenantId;
        private Long memberId;
        private Integer delta;
        private String bizType;
        private String bizNo;
        private String remark;
    }

    /** 会员分群规则预览（marketing 精准营销预览用）。 */
    @Data
    public static class SegmentPreviewReq {
        private Long tenantId;
        private Long segmentId;
        private com.fasterxml.jackson.databind.JsonNode ruleJson;
    }

    @Data
    public static class PointsCheckReq {
        private Long tenantId;
        private Long memberId;
        private Integer points;
    }

    @Data
    public static class GrowthReq {
        private Long tenantId;
        private Long memberId;
        private Integer growth;
        private String bizNo;
    }

    /** 成长值变动（退款追回奖励：delta 负值扣减，最低扣到 0，不降级；幂等 bizNo）。 */
    @Data
    public static class GrowthChangeReq {
        private Long tenantId;
        private Long memberId;
        private Integer delta;
        private String bizNo;
        private String remark;
    }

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
    public static class PointsResultVO {
        private Long memberId;
        private Integer points;
        private String bizNo;

        public PointsResultVO() {}
        public PointsResultVO(Long memberId, Integer points, String bizNo) {
            this.memberId = memberId;
            this.points = points;
            this.bizNo = bizNo;
        }
    }

    @Data
    public static class PointsCheckVO {
        private Long memberId;
        private Integer points;
        private Boolean enough;

        public PointsCheckVO() {}
        public PointsCheckVO(Long memberId, Integer points, Boolean enough) {
            this.memberId = memberId;
            this.points = points;
            this.enough = enough;
        }
    }

    @Data
    public static class GrowthResultVO {
        private Long memberId;
        private Integer growth;
        private Integer tierNo;
        private Boolean levelUp;
    }

    @Data
    public static class BalanceResultVO {
        private Long memberId;
        private BigDecimal balance;
    }

    /** 充值结算流水口径（本金/赠金/赠积分按实际到账流水汇总）。 */
    @Data
    public static class TopupSettlementVO {
        private Boolean exists;
        private Long memberId;
        private BigDecimal principal;
        private BigDecimal giftAmount;
        private Integer giftPoints;
        private BigDecimal balance;
        private Integer points;
    }

    @Data
    public static class SegmentMembersVO {
        private long total;
        private List<Long> memberIds = new ArrayList<>();
    }

    /** 内部创建分群（营销 Agent 多步编排调用，可按 refresh 刷新成员快照）。 */
    @Data
    public static class SegmentCreateReq {
        private Long tenantId;
        private Long operatorId;
        /** 操作人数据范围（ALL/BRAND/STORE/CUSTOM，缺省 ALL） */
        private String dataScope;
        private Long brandId;
        private java.util.List<Long> storeIds;
        private String name;
        private com.fasterxml.jackson.databind.JsonNode ruleJson;
        private Boolean refresh;
    }

    @Data
    public static class SegmentCreateVO {
        private Long segmentId;
        private Integer count;
    }
}
