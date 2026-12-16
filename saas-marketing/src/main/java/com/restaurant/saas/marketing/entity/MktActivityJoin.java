package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("mkt_activity_join")
public class MktActivityJoin {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long activityId;
    private Long memberId;
    private String bizNo;
    private String status;
    private Long couponInstanceId;
    private String reason;
    private LocalDateTime createdAt;
}
