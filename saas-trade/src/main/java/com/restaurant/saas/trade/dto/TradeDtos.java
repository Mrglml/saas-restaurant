package com.restaurant.saas.trade.dto;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** saas-trade 对外接口 DTO。 */
public class TradeDtos {

    @Data
    public static class OrderItemReq {
        private List<String> choices;
        private Long productId;
        private Long skuId;
        private Integer qty;
    }

    @Data
    public static class CartAddReq {
        private Long storeId;
        private Long productId;
        private Long skuId;
        private Integer qty;
        /** 可选：会员 ID（不传用当前登录用户） */
        private Long memberId;
    }

    @Data
    public static class CartQtyReq {
        private Integer qty;
    }

    @Data
    public static class CartItemVO {
        private Long id;
        private Long storeId;
        private Long productId;
        private Long skuId;
        private Integer qty;
        private String productName;
        private String spec;
        private String unit;
        private BigDecimal price;
        private Boolean saleable;
        private BigDecimal amount;
    }

    @Data
    public static class CartVO {
        private Long storeId;
        private Long memberId;
        private int totalQty;
        private BigDecimal totalAmount = BigDecimal.ZERO;
        private boolean allSaleable;
        private List<CartItemVO> items = new ArrayList<>();
    }

    @Data
    public static class CalculateReq {
        @com.fasterxml.jackson.annotation.JsonIgnore
        private boolean dineIn;
        private Long storeId;
        private Long memberId;
        private List<OrderItemReq> items;
        private Long couponInstanceId;
        private Integer usePoints;
    }

    @Data
    public static class LineVO {
        private Long productId;
        private Long skuId;
        private String productName;
        private String spec;
        private String unit;
        private Integer qty;
        private BigDecimal unitPrice;
        private BigDecimal amount;
    }

    @Data
    public static class CalculateVO {
        private Long storeId;
        private Long brandId;
        private Long memberId;
        private List<LineVO> lines = new ArrayList<>();
        private BigDecimal totalAmount;
        private BigDecimal promoAmount;
        private BigDecimal couponAmount;
        private BigDecimal pointsAmount;
        private BigDecimal payableAmount;
        private Integer usedPoints;
        private Integer pointsAvailable;
        private BigDecimal memberDiscountRate;
        private List<MarketingApiDtos.GiftItem> giftItems = new ArrayList<>();
        private List<MarketingApiDtos.Step> steps = new ArrayList<>();
        private List<MarketingApiDtos.AvailableCoupon> availableCoupons = new ArrayList<>();
        private String calcHash;
        private Boolean degraded;
    }

    @Data
    public static class OrderCreateReq {
        private Long storeId;
        private Long memberId;
        private List<OrderItemReq> items;
        private Long couponInstanceId;
        private Integer usePoints;
        private String calcHash;
        private String remark;
    }

    @Data
    public static class OrderCreateVO {
        private String orderNo;
        private String status;
        private String orderType;
        private Long tableId;
        private String tableNo;
        private Integer guestCount;
        private String remark;
        private BigDecimal totalAmount;
        private BigDecimal promoAmount;
        private BigDecimal couponAmount;
        private BigDecimal pointsAmount;
        private BigDecimal payableAmount;
        private Integer usedPoints;
        private LocalDateTime expireTime;
        private String payNo;
        private String payStatus;
        private String calcHash;
        private List<MarketingApiDtos.Step> steps = new ArrayList<>();
    }

    @Data
    public static class OrderItemVO {
        private Long id;
        private Long productId;
        private Long skuId;
        private String productName;
        private String spec;
        private BigDecimal unitPrice;
        private BigDecimal promoUnitPrice;
        private BigDecimal finalUnitPrice;
        private Integer qty;
        private BigDecimal amount;
        private Integer isGift;
        private Integer joinMemberDiscount;
    }

    @Data
    public static class OrderPromoVO {
        private Long id;
        private String promoStage;
        private String promoType;
        private Long activityId;
        private Long couponInstanceId;
        private String title;
        private BigDecimal discountAmount;
        private String giftJson;
    }

    @Data
    public static class ReviewVO {
        private Long id;
        private Long orderId;
        private Long memberId;
        private Long storeId;
        private Integer rating;
        private String tags;
        private String content;
        private LocalDateTime createdAt;
    }

    @Data
    public static class OrderVO {
        private Long id;
        private String orderNo;
        private Long storeId;
        private Long brandId;
        private Long memberId;
        private String orderType;
        private Long activityId;
        private Long groupId;
        private Long tableId;
        private String tableNo;
        private Integer guestCount;
        private String remark;
        private String status;
        private BigDecimal totalAmount;
        private BigDecimal promoAmount;
        private BigDecimal couponAmount;
        private BigDecimal pointsAmount;
        private BigDecimal payableAmount;
        private BigDecimal paidAmount;
        private BigDecimal refundedAmount;
        private Long couponInstanceId;
        private Integer usedPoints;
        private LocalDateTime expireTime;
        private LocalDateTime paidTime;
        private LocalDateTime closedTime;
        private String closeReason;
        private Integer releaseDone;
        private LocalDateTime createdAt;
        private List<OrderItemVO> items = new ArrayList<>();
        private List<OrderPromoVO> promos = new ArrayList<>();
        private List<MarketingApiDtos.Step> steps = new ArrayList<>();
        private ReviewVO review;
    }

    @Data
    public static class OrderSummaryVO {
        private String orderNo;
        private String orderType;
        private Long activityId;
        private Long groupId;
        private Long tableId;
        private String tableNo;
        private Integer guestCount;
        private String remark;
        private String status;
        private Long storeId;
        private Long memberId;
        private BigDecimal totalAmount;
        private BigDecimal promoAmount;
        private BigDecimal couponAmount;
        private BigDecimal pointsAmount;
        private BigDecimal payableAmount;
        private BigDecimal paidAmount;
        private BigDecimal refundedAmount;
        private LocalDateTime expireTime;
        private LocalDateTime paidTime;
        private LocalDateTime closedTime;
        private LocalDateTime createdAt;
    }

    @Data
    public static class CancelReq {
        private String reason;
    }

    @Data
    public static class RefundReq {
        private String requestId;
        private BigDecimal amount;
        private String reason;
    }

    @Data
    public static class RefundResultVO {
        private String orderNo;
        private String orderStatus;
        private String refundNo;
        private String refundStatus;
        private BigDecimal amount;
        private String reason;
        /** 累计已退金额（含本次） */
        private BigDecimal refundedAmount;
        /** 剩余可退金额 */
        private BigDecimal remainingRefundable;
        /** 本次退款后是否已全额退完 */
        private Boolean fullRefund;
    }

    @Data
    public static class ReviewReq {
        private Integer rating;
        private String tags;
        private String content;
    }

    @Data
    public static class SeckillOrderReq {
        private Long activityId;
        private Long skuId;
        private Integer qty;
        private Long storeId;
        private Long memberId;
    }

    @Data
    public static class SeckillOrderVO {
        private String orderNo;
        private String status;
        private String orderType;
        private Long activityId;
        private Long skuId;
        private Long productId;
        private Integer qty;
        private BigDecimal activityPrice;
        private BigDecimal totalAmount;
        private BigDecimal payableAmount;
        private LocalDateTime expireTime;
        private String payNo;
        private String payStatus;
        private Integer stockLeft;
        private List<MarketingApiDtos.Step> steps = new ArrayList<>();
    }

    @Data
    public static class GroupBuyCreateReq {
        private Long activityId;
        private Long productId;
        private Integer qty;
        private Long storeId;
        private Long memberId;
    }

    @Data
    public static class GroupBuyJoinReq {
        private Long productId;
        private Integer qty;
        private Long storeId;
        private Long memberId;
    }

    @Data
    public static class GroupBuyMemberVO {
        private Long memberId;
        private String orderNo;
        private Integer isLeader;
        private LocalDateTime createdAt;
    }

    @Data
    public static class GroupBuyGroupVO {
        private Long id;
        private Long tenantId;
        private Long activityId;
        private String activityName;
        private Integer teamSize;
        private Integer joined;
        private Integer need;
        private String status;
        private LocalDateTime expireTime;
        private Long leaderMemberId;
        private String leaderOrderNo;
        private LocalDateTime createdAt;
        private List<GroupBuyMemberVO> members = new ArrayList<>();
        /** 本次开团/参团产生的订单信息（查询团详情时为 null）。 */
        private String orderNo;
        private String payNo;
        private BigDecimal payableAmount;
        private String payStatus;
    }

    @Data
    public static class RedeemVerifyReq {
        private Long verifyStoreId;
    }

    @Data
    public static class RedeemCodeVO {
        private Long id;
        private String code;
        private String bizType;
        private String bizNo;
        private Long storeId;
        private Long memberId;
        private String status;
        private Long verifyStoreId;
        private Long verifyBy;
        private LocalDateTime verifyTime;
        private LocalDateTime expireTime;
        private LocalDateTime createdAt;
    }

    // ===================== 订单统计（数据报表） =====================

    @Data
    public static class OrderStatsVO {
        private Long totalOrders;
        private Long todayOrders;
        /** 发生过支付（paidTime 非空）的订单数，含后续退款单 */
        private Long paidOrders;
        private Long refundOrders;
        private BigDecimal paidAmount;
        private BigDecimal todayPaidAmount;
        /** 已支付订单的营销让利合计 = 促销 + 券 + 积分抵扣 */
        private BigDecimal promoAmount;
        private BigDecimal refundAmount;
        private BigDecimal avgTicket;
        private List<StatusStatVO> byStatus = new ArrayList<>();
        private List<TypeStatVO> byType = new ArrayList<>();
        /** 近 7 天（含今日）按日统计，date 为 MM-dd */
        private List<DailyStatVO> daily = new ArrayList<>();
        /** 已支付金额前 5 门店 */
        private List<StoreStatVO> topStores = new ArrayList<>();
    }

    @Data
    public static class StatusStatVO {
        private String status;
        private Long count;
        private BigDecimal amount;
    }

    @Data
    public static class TypeStatVO {
        private String orderType;
        private Long count;
        private BigDecimal amount;
    }

    @Data
    public static class DailyStatVO {
        private String date;
        private Long orderCount;
        private BigDecimal paidAmount;
    }

    @Data
    public static class StoreStatVO {
        private Long storeId;
        private Long orderCount;
        private BigDecimal paidAmount;
    }

    // ===================== 桌台（扫码点餐） =====================

    @Data
    public static class TableCreateReq {
        private Long storeId;
        private String tableNo;
        private String name;
        private Integer capacity;
    }

    @Data
    public static class TableUpdateReq {
        private String tableNo;
        private String name;
        private Integer capacity;
    }

    @Data
    public static class TableStatusReq {
        private Integer status;
    }
}
