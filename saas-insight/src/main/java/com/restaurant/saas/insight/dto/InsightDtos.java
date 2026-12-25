package com.restaurant.saas.insight.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 经营参谋（门店经营分析 Agent）接口 DTO：请求、结构化报告、执行轨迹与历史记录。 */
public class InsightDtos {

    /** 执行请求：一句话经营问题；period 可选（last_7_days/last_14_days/last_30_days/this_week/last_week/this_month/last_month）。 */
    @Data
    public static class AgentRunReq {
        private String goal;
        /** 可选：显式指定统计周期（不传则由目标文本解析 / 大模型自主选择） */
        private String period;
        /** 可选：并发幂等键（同租户同键在途重复提交返回 40909） */
        private String idempotencyKey;
    }

    /** 执行轨迹单步：规划说明（thought）或工具调用（tool/args/result/ok/elapsedMs）。 */
    @Data
    public static class AgentStepVO {
        private int index;
        private String thought;
        private String tool;
        private Object args;
        private String result;
        private Boolean ok;
        private long elapsedMs;
    }

    /** 关键指标（本期 vs 上期等长周期）。 */
    @Data
    public static class OverviewVO {
        private String from;
        private String to;
        private String previousFrom;
        private String previousTo;
        private BigDecimal paidAmount = BigDecimal.ZERO;
        private long orderCount;
        private BigDecimal avgTicket = BigDecimal.ZERO;
        private BigDecimal promoAmount = BigDecimal.ZERO;
        private BigDecimal refundAmount = BigDecimal.ZERO;
        private int payingMembers;
        private int repeatBuyers;
        /** 期内复购率（%，如 18.5 表示 18.5%） */
        private double repeatRatePct;
        /** 环比：营收 / 订单 / 客单价 变化率（%，正增长负下降；上期为 0 时记 0） */
        private double revenueChangePct;
        private double orderChangePct;
        private double avgTicketChangePct;
        /** 复购率环比变化（百分点，本期 - 上期） */
        private double repeatRateChangePct;
        private List<DailyPointVO> dailyTrend = new ArrayList<>();
    }

    @Data
    public static class DailyPointVO {
        private String date;
        private BigDecimal paidAmount = BigDecimal.ZERO;
        private long orderCount;
    }

    @Data
    public static class MemberHealthVO {
        private long totalMembers;
        private long newMembers;
        private long dormantMembers;
        private long neverPurchasedMembers;
        private double dormantRatePct;
        private int dormantDays;
    }

    @Data
    public static class CouponEffectVO {
        private long granted;
        private long used;
        private long unused;
        private long expired;
        private double usedRatePct;
        private long prevGranted;
        private long prevUsed;
        private double prevUsedRatePct;
        /** 核销率环比变化（百分点） */
        private double usedRateChangePct;
    }

    @Data
    public static class ProductSalesVO {
        private Long productId;
        private String productName;
        private long qty;
        private BigDecimal amount = BigDecimal.ZERO;
    }

    @Data
    public static class ProductInsightVO {
        private long onSaleProductCount;
        /** 期内有销售的商品数（去重） */
        private long soldProductCount;
        /** 动销率 = soldProductCount / onSaleProductCount（%） */
        private double sellThroughRatePct;
        private List<ProductSalesVO> topProducts = new ArrayList<>();
    }

    @Data
    public static class StoreRankVO {
        private int rank;
        private Long storeId;
        private String storeName;
        private BigDecimal paidAmount = BigDecimal.ZERO;
        private long orderCount;
        private int payingMembers;
        /** 占范围内总营收比例（%） */
        private double sharePct;
    }

    /** 规则诊断命中的异常（证据中的数字全部来自各服务返回，模型只做转述）。 */
    @Data
    public static class AnomalyVO {
        private String code;
        /** HIGH / MEDIUM / LOW */
        private String level;
        private String title;
        private String evidence;
        private String advice;
    }

    /** 行动建议；executable=true 时可一键转交营销 Agent 执行（营销目标由规则生成，非模型编造）。 */
    @Data
    public static class ActionVO {
        private String code;
        private String title;
        private String detail;
        private boolean executable;
        /** 可执行时：提交给营销 Agent（/api/marketing/ai/agent/run）的自然语言目标 */
        private String marketingGoal;
    }

    /** 结构化经营诊断报告（服务端根据数据与规则生成；LLM 仅在此基础上做自然语言解读）。 */
    @Data
    public static class ReportVO {
        private String periodKey;
        private String periodLabel;
        private String from;
        private String to;
        private String previousFrom;
        private String previousTo;
        private String scopeLabel;
        private String generatedAt;
        private OverviewVO overview;
        private MemberHealthVO memberHealth;
        private CouponEffectVO couponEffect;
        private ProductInsightVO productInsight;
        private List<StoreRankVO> storeRanking = new ArrayList<>();
        private List<AnomalyVO> anomalies = new ArrayList<>();
        private List<ActionVO> actions = new ArrayList<>();
        private List<String> highlights = new ArrayList<>();
        /** 数据源暂不可用等降级说明（部分数据缺失时其余指标仍照常返回） */
        private List<String> dataWarnings = new ArrayList<>();
    }

    /** Agent 执行结果：自然语言结论 + 结构化报告 + 执行轨迹 + 运行时信息。 */
    @Data
    public static class AgentRunVO {
        private Long runId;
        private String runtimeRunId;
        private Integer tokensUsed;
        private String fallbackReason;
        private String goal;
        private String periodKey;
        private String periodLabel;
        private String reply;
        /** INSIGHT_LLM / INSIGHT_RULE / INSIGHT_RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private boolean success;
        private int stepCount;
        private long totalElapsedMs;
        private List<AgentStepVO> steps = new ArrayList<>();
        private List<String> suggestions = new ArrayList<>();
        private ReportVO report;
    }

    /** 历史记录（列表不返回 steps / report 明细，详情返回完整内容）。 */
    @Data
    public static class AgentRunHistoryVO {
        private Long id;
        private String runtimeRunId;
        private Integer tokensUsed;
        private String fallbackReason;
        private String goal;
        private String periodKey;
        private String periodLabel;
        private String reply;
        private String source;
        private String sourceLabel;
        private boolean success;
        private int stepCount;
        private long totalElapsedMs;
        private LocalDateTime createdAt;
        /** 触发方式：MANUAL（人工提问）/ PATROL_MANUAL（立即巡检）/ SCHEDULED（定时自主巡检） */
        private String triggerType;
        /** 定时巡检是否命中异常（需要关注） */
        private boolean alerted;
        private ReportVO report;
        private List<AgentStepVO> steps = new ArrayList<>();
    }

    // ===================== 分析 → 执行闭环（一键转交营销 Agent） =====================

    /** 执行请求：人工确认后把某次分析中的可执行建议转交营销 Agent（runId + actionCode 唯一确定一条建议）。 */
    @Data
    public static class ActionExecuteReq {
        private Long runId;
        private String actionCode;
        /** 必须显式为 true：未经人工确认不执行（防止误操作造成真实让利损失） */
        private Boolean confirmed;
    }

    /** 一次建议的执行记录（insight_action_execution）：执行状态、营销 Agent 结果摘要与复盘信息。 */
    @Data
    public static class ActionExecutionVO {
        private Long id;
        private Long runId;
        private String actionCode;
        private String actionTitle;
        private String marketingGoal;
        /** RUNNING / SUCCESS / FAILED */
        private String status;
        private boolean success;
        /** true 表示本次请求命中了已有执行记录（幂等重放，未重复调用营销 Agent） */
        private boolean alreadyExecuted;
        private String reply;
        private String errorMsg;
        private Long marketingRunId;
        private String marketingRuntimeRunId;
        private String marketingSource;
        private String marketingSourceLabel;
        private Integer marketingTokensUsed;
        private String fallbackReason;
        private int marketingStepCount;
        private List<Long> activityIds = new ArrayList<>();
        private Long segmentId;
        private Integer segmentCount;
        private Integer campaignTotal;
        private Integer campaignSent;
        private Integer campaignSkipped;
        private Integer campaignFailed;
        private long elapsedMs;
        private LocalDateTime createdAt;
        /** 复盘状态：PENDING（未到复盘日）/ DONE（已复盘） */
        private String reviewStatus;
        /** 可复盘日期（执行日 + 复盘天数，yyyy-MM-dd） */
        private String reviewReadyAt;
        private ReviewVO review;
    }

    /** 执行后效果复盘：执行日起至今的券发放/核销与基线（等长上一周期）对比 + 规则结论。 */
    @Data
    public static class ReviewVO {
        /** PENDING（未到复盘日）/ DONE */
        private String status;
        private String readyAt;
        private long daysElapsed;
        private String from;
        private String to;
        private long granted;
        private long used;
        private double usedRatePct;
        private long prevGranted;
        private long prevUsed;
        private double prevUsedRatePct;
        private double usedRateChangePct;
        /** GOOD / LOW / NO_DATA */
        private String verdict;
        private String verdictLabel;
        private String summary;
    }

    // ===================== 定时自主巡检 =====================

    /** 巡检配置：开启/关闭每日自动巡检与巡检统计周期。 */
    @Data
    public static class PatrolConfigReq {
        private Boolean enabled;
        /** 必填周期键（last_7_days / last_14_days / last_30_days / this_week / last_week / this_month / last_month） */
        private String periodKey;
    }

    /** 巡检状态：是否开启、上次巡检时间/结果、是否有异常提醒。 */
    @Data
    public static class PatrolConfigVO {
        private boolean enabled;
        private String periodKey;
        private String periodLabel;
        private String scopeLabel;
        private LocalDateTime lastPatrolAt;
        private Long lastRunId;
        private int lastAnomalyCount;
        /** true 表示上次巡检命中异常（前端展示提醒） */
        private boolean hasAlert;
        /** 定时计划说明（来自配置，便于页面展示） */
        private String schedule;
    }

    /** 立即巡检请求：可选覆盖周期（不传用订阅里的周期，默认近 7 天）。 */
    @Data
    public static class PatrolRunNowReq {
        private String periodKey;
    }
}
