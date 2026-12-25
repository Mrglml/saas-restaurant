package com.restaurant.saas.product.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** AI 智能客服（点餐推荐）接口 DTO。 */
public class AiDtos {

    @Data
    public static class OrderAssistantReq {
        private Long storeId;
        private String message;
        private List<ChatTurn> history;
    }

    @Data
    public static class ChatTurn {
        private String role;
        private String content;
    }

    @Data
    public static class OrderAssistantVO {
        private String reply;
        /** LLM / RULE / RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private Long storeId;
        private String storeName;
        private List<Recommendation> recommendations = new ArrayList<>();
        private BigDecimal totalAmount = BigDecimal.ZERO;
        private List<String> suggestions = new ArrayList<>();
    }

    @Data
    public static class Recommendation {
        private Long productId;
        private String name;
        private String spec;
        private String unit;
        private String categoryName;
        private BigDecimal unitPrice;
        private Integer qty;
        private BigDecimal subtotal;
        private Boolean joinMemberDiscount;
        private String reason;
    }

    // ===================== 客服 Agent（只读工具调用 / 规则降级规划） =====================

    @Data
    public static class OrderAgentReq {
        private Long storeId;
        private String message;
        /** 可选：会员 ID（查会员等级/积分/余额、查会员优惠券） */
        private Long memberId;
        private List<ChatTurn> history;
        /** 可选：并发幂等键（同租户同键在途重复提交返回 40909） */
        private String idempotencyKey;
    }

    /** Agent 执行轨迹单步：规划说明（thought）或工具调用（tool/args/result/ok/elapsedMs）。 */
    @Data
    public static class OrderAgentStepVO {
        private int index;
        private String thought;
        private String tool;
        private Object args;
        private String result;
        private Boolean ok;
        private long elapsedMs;
    }

    @Data
    public static class OrderAgentVO {
        /** 落库执行记录 ID（ai_agent_run.id，失败时为空不影响结果） */
        private Long runId;
        /** 运行时本次 run ID（AgentRuntime 上下文） */
        private String runtimeRunId;
        /** 本次 run 累计消耗 Token */
        private Integer tokensUsed;
        /** 大模型调用失败/中断原因：LLM_FAILED / CIRCUIT_OPEN / BUDGET_EXCEEDED / LLM_ERROR */
        private String fallbackReason;
        private String reply;
        /** AGENT_LLM / AGENT_RULE / AGENT_RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private boolean success;
        private Long storeId;
        private String storeName;
        private int stepCount;
        private long totalElapsedMs;
        private List<OrderAgentStepVO> steps = new ArrayList<>();
        private List<Recommendation> recommendations = new ArrayList<>();
        private BigDecimal totalAmount = BigDecimal.ZERO;
        private List<String> suggestions = new ArrayList<>();
    }

    /** 客服 Agent 执行历史（落库 ai_agent_run）：列表不返回 steps，详情返回完整轨迹。 */
    @Data
    public static class OrderAgentHistoryVO {
        private Long id;
        private String runtimeRunId;
        private Integer tokensUsed;
        private String fallbackReason;
        private String message;
        private String reply;
        private String source;
        private String sourceLabel;
        private boolean success;
        private int stepCount;
        private long totalElapsedMs;
        private java.time.LocalDateTime createdAt;
        private List<OrderAgentStepVO> steps = new ArrayList<>();
    }
}
