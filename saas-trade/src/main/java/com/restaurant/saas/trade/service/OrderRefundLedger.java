package com.restaurant.saas.trade.service;

import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeRefundRequest;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import com.restaurant.saas.trade.mapper.TradeRefundMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class OrderRefundLedger {
    private final TradeRefundMapper refunds;
    private final TradeOrderMapper orders;

    public OrderRefundLedger(TradeRefundMapper refunds, TradeOrderMapper orders) {
        this.refunds = refunds;
        this.orders = orders;
    }

    /** 在行锁内读取最新累计金额，提交后再联系支付服务。 */
    @Transactional
    public TradeRefundRequest begin(TradeOrder original, TradeDtos.RefundReq req) {
        TradeOrder o = refunds.lockOrder(original.getTenantId(), original.getOrderNo());
        String key = req != null && StringUtils.hasText(req.getRequestId())
                ? req.getRequestId().trim() : UUID.randomUUID().toString();
        if (!key.matches("[a-zA-Z0-9._:-]{1,64}")) throw new BizException(ErrorCode.BAD_REQUEST, "退款请求号格式错误");
        BigDecimal requested = req == null || req.getAmount() == null ? null : TradeSupport.scale2(req.getAmount());
        TradeRefundRequest prior = refunds.find(o.getTenantId(), o.getOrderNo(), key);
        if (prior != null) {
            if (requested == null ? !prior.full() : requested.compareTo(prior.getAmount()) != 0) {
                throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "退款请求号与原金额不一致");
            }
            if ("FAILED".equals(prior.getState())) throw new BizException(ErrorCode.STATE_CHANGED, "退款已拒绝，请重新申请");
            return prior;
        }
        if (!"PAID".equals(o.getStatus()) && !"COMPLETED".equals(o.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "仅已支付/已完成订单可退款，当前状态: " + o.getStatus());
        }
        BigDecimal paid = TradeSupport.scale2(o.getPaidAmount());
        BigDecimal refunded = TradeSupport.scale2(o.getRefundedAmount());
        BigDecimal remaining = paid.subtract(refunded);
        BigDecimal amount = requested == null ? remaining : requested;
        if (amount.signum() <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "退款金额必须大于 0");
        if (amount.compareTo(remaining) > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "退款金额超过可退金额（可退 " + remaining + "）");
        }
        if (orders.markRefunding(o.getTenantId(), o.getOrderNo()) != 1) {
            throw new BizException(ErrorCode.STATE_CHANGED, "订单状态已变化");
        }
        TradeRefundRequest r = new TradeRefundRequest();
        r.setTenantId(o.getTenantId());
        r.setOrderNo(o.getOrderNo());
        r.setRequestId(key);
        r.setPreviousStatus(o.getStatus());
        r.setAmount(amount);
        r.setPaid(paid);
        r.setCumulative(refunded.add(amount));
        r.setReason(req == null || req.getReason() == null ? "" : TradeSupport.truncate(req.getReason().trim(), 128));
        r.setState("PENDING");
        refunds.insert(r);
        return r;
    }

    @Transactional
    public boolean resolve(TradeRefundRequest r, String refundNo) {
        refunds.lockOrder(r.getTenantId(), r.getOrderNo());
        boolean success = refundNo != null;
        if (refunds.resolve(r.getId(), success ? "REWARDS" : "FAILED", refundNo) == 0) return false;
        int changed = success
                ? orders.applyRefund(r.getTenantId(), r.getOrderNo(), r.getCumulative(), r.finalStatus(), LocalDateTime.now())
                : orders.revertRefunding(r.getTenantId(), r.getOrderNo(), r.getPreviousStatus());
        if (changed != 1) throw new BizException(ErrorCode.STATE_CHANGED, "订单退款状态已变化");
        return true;
    }
}
