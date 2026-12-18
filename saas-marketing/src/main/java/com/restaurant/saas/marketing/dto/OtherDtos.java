package com.restaurant.saas.marketing.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/** 积分商城 / 活动统计等辅助出入参。 */
public class OtherDtos {

    @Data
    public static class PointsItemReq {
        private Long itemId;
        private String refType;
        private Integer qty;
        private Integer pointsPrice;
        private BigDecimal cashPrice;
        private Integer stockTotal;
        private Integer perLimit;
        private Integer sort;
    }

    @Data
    public static class ExchangeReq {
        private Long itemId;
        private Integer qty;
        private Long memberId;
    }

    @Data
    public static class ExchangeVO {
        private String exchangeNo;
        private Long itemId;
        private Integer qty;
        private Integer pointsCost;
        private BigDecimal cashCost;
        private Long couponInstanceId;
        private String couponCode;
        private Long redeemCodeId;
        private String redeemCode;
        private String status;
    }

    @Data
    public static class ActivityStatsVO {
        private Long activityId;
        private String name;
        private String activityType;
        private String status;
        private int couponGranted;
        private int couponUsed;
        private int rewardSuccess;
        private int rewardFailed;
        private int exchangeCount;
        private int quotaTotal;
        private int quotaUsed;
    }

    /** 券与积分报表（券状态/发放渠道/近 7 日趋势 + 发奖积分与积分兑换）。 */
    @Data
    public static class CouponPointsReportVO {
        private CouponSummary coupon;
        private List<CouponTrendPoint> couponTrend;
        private List<NameCount> grantTypes;
        private PointsSummary points;
        private List<BizPointsRow> pointsByBiz;
    }

    @Data
    public static class CouponSummary {
        private int total;
        private int unused;
        private int locked;
        private int used;
        private int expired;
        private int transfers;
        /** 核销率（百分比，保留 1 位小数，如 20.0）。 */
        private double usedRate;
    }

    @Data
    public static class CouponTrendPoint {
        private String date;
        private int granted;
        private int used;
    }

    @Data
    public static class NameCount {
        private String name;
        private int count;

        public NameCount() {}
        public NameCount(String name, int count) {
            this.name = name;
            this.count = count;
        }
    }

    @Data
    public static class PointsSummary {
        private int rewardSuccessCount;
        private int rewardFailedCount;
        private long rewardPointsIssued;
        private long rewardGrowthIssued;
        private int exchangeCount;
        private long exchangePointsCost;
        private BigDecimal exchangeCashCost = BigDecimal.ZERO;
    }

    @Data
    public static class BizPointsRow {
        private String bizType;
        private int records;
        private long points;
        private long growth;
    }
}
