package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("mem_member_rule")
public class MemMemberRule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String scopeType;
    private Long scopeId;
    private String ruleKey;
    private String ruleValue;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
