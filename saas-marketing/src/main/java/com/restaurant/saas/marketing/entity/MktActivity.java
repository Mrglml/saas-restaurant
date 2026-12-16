package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("mkt_activity")
public class MktActivity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String name;
    private String activityType;
    private String scopeType;
    private Long scopeId;
    private String ruleJson;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private Integer priority;
    private Integer quotaTotal;
    private Integer quotaUsed;
    private String status;
    private String description;
    private Long createdBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
