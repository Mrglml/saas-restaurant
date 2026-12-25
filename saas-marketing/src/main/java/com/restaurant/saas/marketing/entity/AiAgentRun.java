package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** AI Agent 执行记录（每次 Agent 运行落一条，含轨迹 JSON 与结果摘要）。 */
@Data
@TableName("ai_agent_run")
public class AiAgentRun {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String agentType;
    private Long userId;
    private String goal;
    private String source;
    private String sourceLabel;
    private Integer success;
    private String reply;
    private Integer stepCount;
    private Long totalElapsedMs;
    private String activityIds;
    private Long segmentId;
    private String stepsJson;
    /** 运行时 run ID（AgentRuntime 上下文，便于串联日志与指标） */
    private String runtimeRunId;
    /** 本次 run 累计 Token */
    private Integer tokensUsed;
    /** 大模型失败/中断原因（空表示未降级） */
    private String fallbackReason;
    private LocalDateTime createdAt;
}
