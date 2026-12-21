package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 退款追回活动奖励记录（mkt_reward_revoke）。 */
@Data
@TableName("mkt_reward_revoke")
public class MktRewardRevoke {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long memberId;
    private Long rewardRecordId;
    private String orderNo;
    private String refundNo;
    private String bizNo;
    private BigDecimal refundAmount;
    private Integer pointsRevoked;
    private Integer growthRevoked;
    private LocalDateTime createdAt;
}
