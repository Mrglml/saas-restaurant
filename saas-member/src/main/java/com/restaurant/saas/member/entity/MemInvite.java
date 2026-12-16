package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("mem_invite")
public class MemInvite {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long inviterMemberId;
    private Long inviteeMemberId;
    private String status;
    private LocalDateTime createdAt;
}
