package com.restaurant.saas.api.marketing;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** saas-marketing 内部接口契约（/internal/marketing/**，trade/pay 调用）。 */
public class MarketingApiDtos {

    @Data
    public static class CalcItem {
        private Long productId;
        private Long skuId;
        private Long categoryId;
        private String productName;
        private String spec;
        private String unit;
        private Integer qty;
        private BigDecimal unitPrice;
        private Boolean joinMemberDiscount;
    }

    @Data
    public static class CalculateReq {
        private Long tenantId;
        private Long storeId;
        private Long brandId;
        private Long memberId;
        private List<CalcItem> items;
        private Long couponInstanceId;
        private Integer usePoints;
        private String calcHash;
    }

    @Data
    public static class StepHit {
        private Long activityId;
        private String type;
        private String title;
        private String rule;
        private String value;
        private Long instanceId;
        private Integer points;
        private String rate;
        private BigDecimal discountAmount;
    }

    @Data
    public static class Step {
        private String stage;
        private BigDecimal base;
        private BigDecimal discount;
        private BigDecimal after;
        private List<StepHit> hits = new ArrayList<>();
    }

    @Data
    public static class GiftItem {
        private Long productId;
        private Integer qty;
        private Long activityId;
        private String title;
    }

    @Data
    public static class AvailableCoupon {
        private Long instanceId;
        private Long activityId;
        private String title;
        private BigDecimal deduct;
    }

    @Data
    public static class CalculateResp {
        private BigDecimal totalAmount;
        private BigDecimal promoAmount;
        private BigDecimal couponAmount;
        private BigDecimal pointsAmount;
        private BigDecimal payableAmount;
        private Integer usedPoints;
        private Integer pointsAvailable;
        private Integer memberTierNo;
        private BigDecimal memberDiscountRate;
        private List<GiftItem> giftItems = new ArrayList<>();
        private List<Step> steps = new ArrayList<>();
        private List<AvailableCoupon> availableCoupons = new ArrayList<>();
        private List<Long> involvedActivityIds = new ArrayList<>();
        private String calcHash;
        private Boolean degraded;
    }

    @Data
    public static class CouponOpReq {
        private Long tenantId;
        private Long instanceId;
        private String orderNo;
        private Long memberId;
        private Integer ttlSeconds;
    }

    @Data
    public static class CouponOpResp {
        private Long instanceId;
        private String status;
        private String lockedOrderNo;
    }

    @Data
    public static class GrantReq {
        private Long tenantId;
        private Long activityId;
        private Long memberId;
        private Integer qty;
        private String grantType;
        private String bizNo;
        private Long operatorId;
    }

    @Data
    public static class GrantResp {
        private Long instanceId;
        private String code;
        private Boolean skipped;
        private String reason;
    }

    @Data
    public static class DispatchReq {
        private Long tenantId;
        private Long memberId;
        private String eventType;
        private String bizKey;
        private Long storeId;
        private Long brandId;
        private String orderNo;
        private BigDecimal amount;
        private Integer levelNo;
        private Integer orderTimes;
    }

    @Data
    public static class AppliedReward {
        private Long activityId;
        private String status;
        private String reason;
        private List<GrantResp> coupons = new ArrayList<>();
        private Integer points;
        private Integer growth;
    }

    @Data
    public static class DispatchResp {
        private Boolean handled;
        private Boolean orderRewardApplied;
        private List<AppliedReward> applied = new ArrayList<>();
    }

    @Data
    public static class TopupSettleReq {
        private Long tenantId;
        private Long memberId;
        private String payNo;
        private BigDecimal amount;
        private Long storeId;
        private Long brandId;
    }

    @Data
    public static class TopupSettleResp {
        private Long memberId;
        private BigDecimal amount;
        private BigDecimal giftAmount;
        private Integer giftPoints;
        private List<Long> couponInstanceIds = new ArrayList<>();
        private BigDecimal balance;
    }

    @Data
    public static class SeckillReq {
        private Long tenantId;
        private Long activityId;
        private Long skuId;
        private Integer qty;
        private Long memberId;
        private String bizNo;
    }

    @Data
    public static class SeckillResp {
        private Long activityId;
        private Long skuId;
        private Long productId;
        private BigDecimal activityPrice;
        private Integer stockLeft;
    }

    @Data
    public static class SeckillReleaseReq {
        private Long tenantId;
        private Long activityId;
        private Long skuId;
        private Integer qty;
        private String bizNo;
    }

    @Data
    public static class ItemSnap {
        private Long id;
        private String itemType;
        private Long itemId;
        private String refType;
        private Integer qty;
        private BigDecimal activityPrice;
        private BigDecimal discountRate;
        private Integer pointsPrice;
        private BigDecimal cashPrice;
        private Integer stockTotal;
        private Integer stockLeft;
        private Integer perLimit;
    }

    @Data
    public static class SkuSnap {
        private Long id;
        private Long productId;
        private Long skuId;
        private BigDecimal activityPrice;
        private Integer stockTotal;
        private Integer stockLeft;
        private Integer perLimit;
    }

    @Data
    public static class ActivitySnapshot {
        private Long id;
        private Long tenantId;
        private String name;
        private String activityType;
        private String scopeType;
        private Long scopeId;
        private String ruleJson;
        private String status;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private List<ItemSnap> items = new ArrayList<>();
        private List<SkuSnap> skus = new ArrayList<>();
    }

    /** 退款追回奖励请求（trade 退款成功后调用，内部接口 /internal/marketing/rewards/revoke）：按累计退款比例追回积分/成长值。 */
    @Data
    public static class RevokeReq {
        private Long tenantId;
        private Long memberId;
        private String orderNo;
        private String refundNo;
        /** 本次退款金额 */
        private BigDecimal refundAmount;
        /** 累计已退金额（含本次） */
        private BigDecimal refundedTotal;
        /** 订单实付金额 */
        private BigDecimal paidAmount;
        /** 本次退款后是否已全额退完 */
        private Boolean fullRefund;
    }

    @Data
    public static class RevokeResp {
        private boolean revoked;
        private int records;
        private int pointsRevoked;
        private int growthRevoked;
        private String message = "";
    }

    /** 会员券查询（AI 客服只读工具用，内部接口 /internal/marketing/members/{memberId}/coupons）。 */
    @Data
    public static class MemberCouponBrief {
        private Long instanceId;
        private Long activityId;
        private String name;
        private String couponType;
        private BigDecimal thresholdAmount;
        private BigDecimal discountAmount;
        private BigDecimal discountRate;
        private String scopeType;
        private Long scopeId;
        private String status;
        private LocalDateTime validFrom;
        private LocalDateTime validTo;
    }

    @Data
    public static class MemberCouponsResp {
        private Long memberId;
        private long total;
        private long usable;
        private List<MemberCouponBrief> coupons = new ArrayList<>();
    }
}
