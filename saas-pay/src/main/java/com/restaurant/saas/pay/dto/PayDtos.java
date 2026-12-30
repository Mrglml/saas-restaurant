package com.restaurant.saas.pay.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** saas-pay 对外接口 DTO。 */
public class PayDtos {

    /** 模拟渠道回调：{payNo, amount, success}。 */
    @Data
    public static class NotifyReq {
        private String phoneTail;
        private String payNo;
        private BigDecimal amount;
        private Boolean success;
    }

    @Data
    public static class NotifyVO {
        private String payNo;
        private String status;
        private String bizType;
        private String bizNo;
        private BigDecimal amount;
        private Long tenantId;
        private Long storeId;
        private Long memberId;
        private LocalDateTime notifyTime;
        /** 本次回调是否改变了支付单状态（重复回调为 false）。 */
        private Boolean changed;
        private String bizResult;
        private Boolean orderPaidChanged;
        private BigDecimal giftAmount;
        private Integer giftPoints;
        private BigDecimal balance;
        private List<Long> couponInstanceIds = new ArrayList<>();
    }
}
