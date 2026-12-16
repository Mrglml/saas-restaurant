package com.restaurant.saas.pay.controller;

import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.pay.dto.PayDtos;
import com.restaurant.saas.pay.service.PayService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 支付对外接口（/api/pay/**）；/mock-notify 在网关白名单内（模拟渠道异步回调）。 */
@RestController
@RequestMapping("/api/pay")
public class PayController {

    private final PayService payService;

    public PayController(PayService payService) {
        this.payService = payService;
    }

    /** 充值支付单（普通订单支付单由 trade 下单时内部创建）。 */
    @PostMapping("/payments")
    public R<PayApiDtos.PaymentVO> create(@RequestBody PayApiDtos.PaymentCreateReq req) {
        UserContext ctx = UserContextHolder.require();
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        req.setTenantId(ctx.getTenantId());
        if (req.getBizType() == null || req.getBizType().trim().isEmpty()) req.setBizType("TOPUP");
        if (!"TOPUP".equals(req.getBizType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该接口仅支持充值支付单(bizType=TOPUP)，订单支付单由下单接口创建");
        }
        if (req.getAmount() == null || req.getAmount().signum() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "充值金额必须大于 0");
        }
        Long memberId = req.getMemberId() != null && req.getMemberId() > 0 ? req.getMemberId() : ctx.getUserId();
        if (memberId == null || memberId <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 必填");
        req.setMemberId(memberId);
        if (req.getPayNo() == null || req.getPayNo().trim().isEmpty()) {
            req.setPayNo(PayService.nextPayNo());
        }
        if (req.getBizNo() == null || req.getBizNo().trim().isEmpty()) {
            // 未传充值单号时默认由 payNo 派生（同一 payNo 重复提交保持幂等）
            req.setBizNo(req.getPayNo());
        }
        if (req.getStoreId() == null) req.setStoreId(0L);
        return R.ok(payService.createPayment(req));
    }

    @GetMapping("/payments/{payNo}")
    public R<PayApiDtos.PaymentVO> get(@PathVariable("payNo") String payNo) {
        return R.ok(payService.getPayment(UserContextHolder.require(), payNo));
    }

    @PostMapping("/mock-notify")
    public R<PayDtos.NotifyVO> mockNotify(@RequestBody PayDtos.NotifyReq req) {
        return R.ok(payService.mockNotify(req));
    }

    @PostMapping("/refunds")
    public R<PayApiDtos.RefundVO> refund(@RequestBody PayApiDtos.RefundReq req) {
        UserContext ctx = UserContextHolder.require();
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        req.setTenantId(ctx.getTenantId());
        return R.ok(payService.refund(req));
    }
}
