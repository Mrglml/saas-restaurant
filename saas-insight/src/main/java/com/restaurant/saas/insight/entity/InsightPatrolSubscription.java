package com.restaurant.saas.insight.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 定时巡检订阅（insight_patrol_subscription）：每用户一条，记录自动巡检开关、周期、
 * 数据范围快照（调度时据此重建 UserContext 执行分析）与上次巡检结果。
 */
@Data
@TableName("insight_patrol_subscription")
public class InsightPatrolSubscription {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long userId;
    private String username;
    private String dataScope;
    private Long brandId;
    private String storeIds;
    private String periodKey;
    private Integer enabled;
    /** 上次成功巡检日期（yyyy-MM-dd，用于原子抢占避免重复巡检） */
    private String lastPatrolDate;
    private Long lastRunId;
    private Integer lastAnomalyCount;
    private LocalDateTime lastPatrolAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
