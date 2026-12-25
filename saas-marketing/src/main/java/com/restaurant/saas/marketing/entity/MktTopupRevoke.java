package com.restaurant.saas.marketing.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 充值退款冲正记录（mkt_topup_revoke，按 tenant_id + refund_no 幂等）。 */
@Data
@TableName("mkt_topup_revoke")
public class MktTopupRevoke {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long tenantId;
    private Long memberId;
    private String payNo;
    private String refundNo;
    private BigDecimal principalReversed;
    private BigDecimal giftAmountReversed;
    private Integer giftPointsReversed;
    private Integer revokedCoupons;
    private BigDecimal balanceAfter;
    private LocalDateTime createdAt;
}
