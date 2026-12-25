package com.restaurant.saas.api.insight;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 经营洞察（saas-insight 聚合服务）调用的内部接口契约：/internal/{trade,member,marketing,product}/insight/**。
 * 所有金额保留 2 位小数；比例字段为 0~1 的小数（如 0.185 表示 18.5%）；日期为 yyyy-MM-dd。
 * 口径以各服务实现注释为准，saas-insight 只做聚合、对比与规则诊断，不重复计算业务指标。
 */
public class InsightApiDtos {

    // ===================== 交易（trade） =====================

    /** 一个统计周期的交易核心指标。有效订单 = 已支付且未全额退款的订单（含部分退款，按净额计入营收）。 */
    @Data
    public static class PeriodOverview {
        private String from;
        private String to;
        /** 净营收 = Σ(实付 - 已退款) */
        private BigDecimal paidAmount = BigDecimal.ZERO;
        /** 有效订单数 */
        private long orderCount;
        /** 客单价 = 净营收 / 有效订单数 */
        private BigDecimal avgTicket = BigDecimal.ZERO;
        /** 营销让利 = 促销 + 券 + 积分抵扣 */
        private BigDecimal promoAmount = BigDecimal.ZERO;
        /** 退款金额（本期内支付订单的退款 + 本期内全额退款订单的实付） */
        private BigDecimal refundAmount = BigDecimal.ZERO;
        /** 有有效订单的会员数（去重，匿名订单不计） */
        private int payingMembers;
        /** 期内有效订单 >= 2 笔的会员数 */
        private int repeatBuyers;
        /** 期内复购率 = repeatBuyers / payingMembers（0~1） */
        private double repeatRate;
    }

    @Data
    public static class DailyPoint {
        private String date;
        private BigDecimal paidAmount = BigDecimal.ZERO;
        private long orderCount;
    }

    @Data
    public static class StoreSales {
        private Long storeId;
        private BigDecimal paidAmount = BigDecimal.ZERO;
        private long orderCount;
        private int payingMembers;
    }

    @Data
    public static class ProductSales {
        private Long productId;
        private String productName;
        private long qty;
        private BigDecimal amount = BigDecimal.ZERO;
    }

    /** 交易洞察报表：当前周期 + 等长上一周期（环比基线）。 */
    @Data
    public static class TradeReport {
        private PeriodOverview current = new PeriodOverview();
        private PeriodOverview previous = new PeriodOverview();
        /** 当前周期按日趋势（仅当前周期，按日期升序） */
        private List<DailyPoint> daily = new ArrayList<>();
        /** 当前周期门店营收排行（降序） */
        private List<StoreSales> storeRanking = new ArrayList<>();
        /** 当前周期热销商品 TOP（按销售额降序，最多 10 个） */
        private List<ProductSales> topProducts = new ArrayList<>();
        /** 当前周期有销售的商品数（去重 productId，用于计算动销率） */
        private int soldProductCount;
    }

    // ===================== 会员（member） =====================

    /** 会员健康度：总量、新增、沉睡（有过消费但超过 N 天未到店）、从未消费。 */
    @Data
    public static class MemberHealth {
        private String from;
        private String to;
        private int dormantDays = 30;
        private long totalMembers;
        /** 期内新注册会员数 */
        private long newMembers;
        /** 沉睡会员：最近一次消费距今超过 dormantDays 天 */
        private long dormantMembers;
        /** 从未消费会员：无消费统计或最近一次消费为空 */
        private long neverPurchasedMembers;
        /** 沉睡率 = dormantMembers / totalMembers */
        private double dormantRate;
    }

    // ===================== 营销（marketing） =====================

    /** 券效果：期内发放 / 核销 / 核销率，以及上一周期（环比基线）。 */
    @Data
    public static class CouponEffect {
        private String from;
        private String to;
        /** 期内发放的券张数（按券实例创建时间） */
        private long granted;
        /** 期内核销的券张数（按券实例核销时间） */
        private long used;
        /** 期内发放券中仍为 UNUSED 的张数 */
        private long unused;
        /** 期内发放券中已过期（EXPIRED）的张数 */
        private long expired;
        /** 核销率 = used / granted（0~1） */
        private double usedRate;
        /** 上一周期同口径数据（环比基线） */
        private CouponEffect previous;
    }

    // ===================== 商品（product） =====================

    @Data
    public static class ProductCatalog {
        /** 租户在售商品（SPU）数 */
        private long onSaleProductCount;
        /** 指定门店在售的门店商品数（未指定门店时为 0） */
        private long onSaleStoreProductCount;
    }
}
