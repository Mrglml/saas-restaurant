package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("mem_point_log")
public class MemPointLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long memberId;
    private String bizType;
    private String bizNo;
    private Integer pointsDelta;
    private Integer growthDelta;
    private Integer pointsAfter;
    private Integer growthAfter;
    private String remark;
    private LocalDateTime createdAt;
}
