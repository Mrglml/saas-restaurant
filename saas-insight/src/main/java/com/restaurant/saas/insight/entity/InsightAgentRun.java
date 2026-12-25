package com.restaurant.saas.insight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 经营参谋 Agent 执行记录（每次运行落一条：目标、统计周期、来源、结论、结构化报告与完整轨迹 JSON）。 */
@Data
@TableName("insight_agent_run")
public class InsightAgentRun {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long userId;
    private String goal;
    private String periodKey;
    private String periodLabel;
    private String source;
    private String sourceLabel;
    private Integer success;
    private String reply;
    private Integer stepCount;
    private Long totalElapsedMs;
    private String stepsJson;
    private String reportJson;
    private String runtimeRunId;
    private Integer tokensUsed;
    private String fallbackReason;
    /** MANUAL / PATROL_MANUAL / SCHEDULED */
    private String triggerType;
    /** 定时巡检是否命中异常（需要关注） */
    private Integer alerted;
    private LocalDateTime createdAt;
}
