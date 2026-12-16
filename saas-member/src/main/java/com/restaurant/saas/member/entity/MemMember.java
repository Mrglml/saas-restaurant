package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mem_member")
public class MemMember {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long brandId;
    private String phone;
    private String phoneMask;
    private String name;
    private String nickname;
    private Integer gender;
    private Integer tierNo;
    private Integer growth;
    private Integer points;
    private BigDecimal balance;
    private Long registerStoreId;
    private String inviteCode;
    private Long inviterId;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
