package com.restaurant.saas.member.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("mem_member_stats")
public class MemMemberStats {
    private Long tenantId;
    private Long memberId;
    private Integer orderCount;
    private BigDecimal totalAmount;
    private BigDecimal avgAmount;
    private LocalDateTime lastOrderTime;
    private Long lastOrderStoreId;
    private LocalDateTime updatedAt;
}
