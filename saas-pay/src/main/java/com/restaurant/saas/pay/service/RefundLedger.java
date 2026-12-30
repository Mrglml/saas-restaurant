package com.restaurant.saas.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.pay.entity.PayPayment;
import com.restaurant.saas.pay.entity.PayRefund;
import com.restaurant.saas.pay.mapper.PayPaymentMapper;
import com.restaurant.saas.pay.mapper.PayRefundMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 同一支付单串行预占额度。先提交退款号，再调用营销，远程调用期间不持有数据库锁。 */
@Service
public class RefundLedger {
    private final PayPaymentMapper payments;
    private final PayRefundMapper refunds;

    public RefundLedger(PayPaymentMapper payments, PayRefundMapper refunds) {
        this.payments = payments;
        this.refunds = refunds;
    }

    /** 先持久化渠道归属，未知结果保持占用，使用同一支付号重试。 */
    @Transactional
    public boolean debit(PayPayment payment, java.util.function.Consumer<PayPayment> charge) {
        PayPayment p = payments.lockPayment(payment.getTenantId(), payment.getPayNo());
        if (!"BALANCE".equals(p.getChannel()) || !"ORDER".equals(p.getBizType()))
            throw new BizException(ErrorCode.STATE_CHANGED,"支付渠道已变化");
        if ("SUCCESS".equals(p.getStatus())) return false;
        if (!"INIT".equals(p.getStatus())) throw new BizException(ErrorCode.STATE_CHANGED,"支付单不可用");
        try {
            charge.accept(p);
        } catch (BizException e) {
            if (e.getCode()!=ErrorCode.BAD_REQUEST.getCode()) throw e;
            p.setChannel("MOCK");
            payments.updateById(p);
            return false;
        }
        p.setStatus("SUCCESS");
        p.setNotifyTime(LocalDateTime.now());
        p.setUpdatedAt(p.getNotifyTime());
        payments.updateById(p);
        return true;
    }

    private List<PayRefund> history(PayPayment p) {
        return refunds.selectList(new LambdaQueryWrapper<PayRefund>()
                .eq(PayRefund::getTenantId, p.getTenantId()).eq(PayRefund::getPayNo, p.getPayNo())
                .last("FOR UPDATE"));
    }

    /** 返回本次退款后的累计金额。相同请求沿用原退款号，已经成功则直接重放。 */
    @Transactional
    public BigDecimal reserve(PayRefund draft) {
        PayPayment p = payments.lockPayment(draft.getTenantId(), draft.getPayNo());
        if (p == null || !"SUCCESS".equals(p.getStatus())) {
            throw new BizException(ErrorCode.STATE_CHANGED, "支付单当前不可退款");
        }
        BigDecimal refunded = BigDecimal.ZERO;
        PayRefund pending = null;
        LocalDateTime now = LocalDateTime.now();
        for (PayRefund row : history(p)) {
            if (draft.getRequestId().equals(row.getRequestId())) {
                if (draft.getAmount().compareTo(row.getAmount()) != 0 || !draft.getBizNo().equals(row.getBizNo())) {
                    throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "退款请求号与原请求不一致");
                }
                if ("FAILED".equals(row.getStatus())) {
                    throw new BizException(ErrorCode.STATE_CHANGED, "该退款已被拒绝，请重新申请");
                }
                draft.setId(row.getId());
                draft.setRefundNo(row.getRefundNo());
                if ("SUCCESS".equals(row.getStatus())) {
                    draft.setStatus("SUCCESS");
                    return BigDecimal.ZERO;
                }
            }
            if ("SUCCESS".equals(row.getStatus())) refunded = refunded.add(row.getAmount());
            if ("INIT".equals(row.getStatus())) pending = row;
        }
        if (pending != null && (!draft.getRequestId().equals(pending.getRequestId())
                || pending.getClaimUntil() != null && pending.getClaimUntil().isAfter(now))) {
            throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "该支付单有退款待确认，请用原请求号重试");
        }
        BigDecimal total = refunded.add(draft.getAmount());
        if (total.compareTo(p.getAmount()) > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "退款金额超过可退金额（可退 " + p.getAmount().subtract(refunded) + "）");
        }
        // 订单模拟退款没有外部冲正，预占和成功在一个事务内完成。
        if ("ORDER".equals(p.getBizType()) && !"BALANCE".equals(p.getChannel())) {
            draft.setStatus("SUCCESS");
            draft.setRefundedTime(now);
        } else {
            draft.setClaimUntil(now.plusMinutes(2).withNano(0));
        }
        if (draft.getId() == null) refunds.insert(draft);
        else refunds.updateById(draft);
        return total;
    }

    public void finish(PayRefund r, String status) {
        int changed = refunds.update(null, new LambdaUpdateWrapper<PayRefund>()
                .eq(PayRefund::getId, r.getId()).eq(PayRefund::getStatus, "INIT")
                .eq(PayRefund::getClaimUntil, r.getClaimUntil())
                .set(PayRefund::getStatus, status).set(PayRefund::getClaimUntil, null)
                .set("SUCCESS".equals(status), PayRefund::getRefundedTime, LocalDateTime.now()));
        if (changed != 1) throw new BizException(ErrorCode.STATE_CHANGED, "退款处理状态已变化，请重查");
    }

    /** 仅处理已关闭订单的模拟收款。退款流水和支付单关闭在同一本地事务中完成。 */
    @Transactional
    public void reverseClosed(PayPayment payment) {
        PayPayment p = payments.lockPayment(payment.getTenantId(), payment.getPayNo());
        if ("CLOSED".equals(p.getStatus())) return;
        if (!"ORDER".equals(p.getBizType()) || !"SUCCESS".equals(p.getStatus()) || !("MOCK".equals(p.getChannel()) || "BALANCE".equals(p.getChannel()))) {
            throw new BizException(ErrorCode.STATE_CHANGED, "支付单不可自动冲正");
        }
        BigDecimal remaining = p.getAmount();
        for (PayRefund r : history(p)) {
            if ("INIT".equals(r.getStatus())) throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "退款处理中");
            if ("SUCCESS".equals(r.getStatus())) remaining = remaining.subtract(r.getAmount());
        }
        if (remaining.signum() > 0 && "BALANCE".equals(p.getChannel()))
            throw new BizException(ErrorCode.STATE_CHANGED,"余额退款尚未完成");
        if (remaining.signum() > 0) {
            PayRefund r = new PayRefund();
            r.setTenantId(p.getTenantId());
            r.setPayNo(p.getPayNo());
            r.setBizNo(p.getBizNo());
            r.setRefundNo(PayService.nextRefundNo());
            r.setAmount(remaining);
            r.setReason("订单关闭后收到模拟付款，自动原路退回");
            r.setStatus("SUCCESS");
            r.setRefundedTime(LocalDateTime.now());
            refunds.insert(r);
        }
        if (payments.closeReversed(p.getId()) != 1) throw new BizException(ErrorCode.STATE_CHANGED, "冲正状态变化");
    }
}
