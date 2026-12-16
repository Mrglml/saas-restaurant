package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("mem_member_rule_audit")
public class MemMemberRuleAudit {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private String scopeType;
    private Long scopeId;
    private String ruleKey;
    private String action;
    private String oldValue;
    private String newValue;
    private Integer removedStoreOverrides;
    private Long operatorId;
    private String traceId;
    private LocalDateTime createdAt;
}
