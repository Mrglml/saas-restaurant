package com.restaurant.saas.marketing.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** AI 营销活动助手接口 DTO（自然语言/语音 → 活动草案 → 创建）。 */
public class AiDtos {

    /** 草案生成请求：用户手动输入或语音转写的活动描述。 */
    @Data
    public static class ActivityAssistantReq {
        private String text;
    }

    /** 活动草案（解析 + 规则校验结果，不落库）；valid=true 时可回传 confirm 接口创建。 */
    @Data
    public static class ActivityDraftVO {
        private boolean valid;
        /** LLM / RULE / RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private String reply;
        private String error;
        private String activityType;
        private String activityTypeName;
        private String name;
        private String description;
        private String scopeType;
        private JsonNode ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private List<String> warnings = new ArrayList<>();
        private List<String> suggestions = new ArrayList<>();
    }

    /** 确认创建请求：回传草案字段，enable=true 时创建后立即启用。 */
    @Data
    public static class ActivityConfirmReq {
        private String activityType;
        private String name;
        private String description;
        private String scopeType;
        private JsonNode ruleJson;
        private LocalDateTime startTime;
        private LocalDateTime endTime;
        private Boolean enable;
    }

    /** 创建结果：活动 + 是否已启用（启用失败时保留草稿并给出原因）。 */
    @Data
    public static class ActivityCreateResultVO {
        private ActivityDtos.ActivityVO activity;
        private boolean enabled;
        private String enableError;
        private String reply;
    }

    // ===================== AI Agent（多步工具调用 / 规则规划） =====================

    /** Agent 执行目标（一句话，如「给全部会员发一张满100减20的券并执行，告诉我结果」）。 */
    @Data
    public static class AgentRunReq {
        private String goal;
        /** 可选：并发幂等键（同租户同键在途重复提交返回 40909，防重复创建活动/发券） */
        private String idempotencyKey;
    }

    /** Agent 执行轨迹单步：规划说明（thought）或工具调用（tool/args/result/ok/elapsedMs）。 */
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

    @Data
    public static class AgentRunVO {
        /** 落库执行记录 ID（ai_agent_run.id，失败时为 null 不影响结果） */
        private Long runId;
        /** 运行时本次 run ID（AgentRuntime 上下文） */
        private String runtimeRunId;
        /** 本次 run 累计消耗 Token（大模型调用返回的 usage.total_tokens 之和） */
        private Integer tokensUsed;
        /** 大模型调用失败/中断原因：LLM_FAILED / CIRCUIT_OPEN / BUDGET_EXCEEDED / LLM_ERROR */
        private String fallbackReason;
        private String goal;
        private String reply;
        /** AGENT_LLM / AGENT_RULE / AGENT_RULE_FALLBACK */
        private String source;
        private String sourceLabel;
        private boolean success;
        private int stepCount;
        private long totalElapsedMs;
        private List<AgentStepVO> steps = new ArrayList<>();
        private List<String> suggestions = new ArrayList<>();
        private List<Long> activityIds = new ArrayList<>();
        private Long segmentId;
        private Integer segmentCount;
        private Integer campaignTotal;
        private Integer campaignSent;
        private Integer campaignSkipped;
        private Integer campaignFailed;
    }

    /** Agent 执行历史（落库 ai_agent_run）：列表不返回 steps，详情返回完整轨迹。 */
    @Data
    public static class AgentRunHistoryVO {
        private Long id;
        private String runtimeRunId;
        private Integer tokensUsed;
        private String fallbackReason;
        private String goal;
        private String reply;
        private String source;
        private String sourceLabel;
        private boolean success;
        private int stepCount;
        private long totalElapsedMs;
        private List<Long> activityIds = new ArrayList<>();
        private Long segmentId;
        private LocalDateTime createdAt;
        private List<AgentStepVO> steps = new ArrayList<>();
    }
}
