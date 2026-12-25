package com.restaurant.saas.insight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 经营参谋建议执行记录（insight_action_execution）：
 * 一次「人工确认 → 转交营销 Agent 执行」的完整留痕（状态、结果摘要、执行范围快照、复盘 JSON）。
 * 唯一约束 (tenant_id, run_id, action_code) 保证同一条建议只执行一次（幂等）。
 */
@Data
@TableName("insight_action_execution")
public class InsightActionExecution {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long userId;
    private Long runId;
    private String actionCode;
    private String actionTitle;
    private String marketingGoal;
    /** 执行时的数据范围快照（复盘按同一范围取券效果） */
    private String execDataScope;
    private Long execBrandId;
    private String execStoreIds;
    /** RUNNING / SUCCESS / FAILED */
    private String status;
    private Integer success;
    private String reply;
    private String errorMsg;
    private Long marketingRunId;
    private String marketingRuntimeRunId;
    private String marketingSource;
    private String marketingSourceLabel;
    private Integer marketingTokensUsed;
    private Integer marketingStepCount;
    private String fallbackReason;
    private String activityIdsJson;
    private Long segmentId;
    private Integer segmentCount;
    private Integer campaignTotal;
    private Integer campaignSent;
    private Integer campaignSkipped;
    private Integer campaignFailed;
    private Long elapsedMs;
    /** PENDING / DONE */
    private String reviewStatus;
    private String reviewJson;
    private LocalDateTime reviewedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
