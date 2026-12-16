package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("mkt_reward_record")
public class MktRewardRecord {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long memberId;
    private Long activityId;
    private String bizKey;
    private String bizType;
    private String rewardsJson;
    private String status;
    private String failReason;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
