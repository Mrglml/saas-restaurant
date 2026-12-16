package com.restaurant.saas.marketing.dto;

import lombok.Data;

import java.math.BigDecimal;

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
}
