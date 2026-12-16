package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mem_member_level")
public class MemMemberLevel {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Integer levelNo;
    private String name;
    private Integer growthThreshold;
    private BigDecimal benefitDiscount;
    private String icon;
    private String rightsJson;
    private Integer status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
