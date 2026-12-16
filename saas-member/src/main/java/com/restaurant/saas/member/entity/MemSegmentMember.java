package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("mem_segment_member")
public class MemSegmentMember {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long segmentId;
    private Long memberId;
    private LocalDateTime createdAt;
}
