package com.restaurant.saas.pay.controller;

import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.pay.dto.PayDtos;
import com.restaurant.saas.pay.service.PayService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 支付对外接口（/api/pay/**）；/mock-notify 为演示回调，需登录（网关白名单已移除），并受 PAY_MOCK_ENABLED 开关控制。 */
@RestController
@RequestMapping("/api/pay")
public class PayController {

    private final PayService payService;
    private final boolean mockNotifyEnabled;

    public PayController(PayService payService,
                         @Value("${saas.pay.mock.enabled:${PAY_MOCK_ENABLED:false}}") boolean mockNotifyEnabled) {
        this.payService = payService;
        this.mockNotifyEnabled = mockNotifyEnabled;
    }

    /** 充值支付单（普通订单支付单由 trade 下单时内部创建）。 */
    @PostMapping("/payments")
@RequiresPermission("pay:payment:write")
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
        // 数据范围与会员存在性校验在幂等返回前完成（不存在会员/跨店会员/跨店 storeId 直接拒绝）
        return R.ok(payService.createTopupPayment(ctx, req));
    }

    @GetMapping("/payments/{payNo}")
@RequiresPermission("pay:payment:list")
    public R<PayApiDtos.PaymentVO> get(@PathVariable("payNo") String payNo) {
        return R.ok(payService.getPayment(UserContextHolder.require(), payNo));
    }

    @PostMapping("/balance-pay")
    @RequiresPermission(value={"pay:payment:write","trade:order:write","member:member:list"},
            logical=com.restaurant.saas.framework.security.Logical.AND)
    public R<PayDtos.NotifyVO> balance(@RequestBody PayDtos.NotifyReq req) {
        return R.ok(payService.balancePay(UserContextHolder.require(),req));
    }

    @PostMapping("/mock-notify")
@RequiresPermission("pay:payment:write")
    public R<PayDtos.NotifyVO> mockNotify(@RequestBody PayDtos.NotifyReq req) {
        UserContext ctx = UserContextHolder.require();
        if (!mockNotifyEnabled) {
            throw new BizException(ErrorCode.FORBIDDEN, "模拟支付回调已关闭（PAY_MOCK_ENABLED=false）");
        }
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        // 仅允许操作当前登录租户/数据范围内的支付单；越权由 PayService 统一校验（40301）
        payService.assertNotifyAccess(ctx, req.getPayNo());
        return R.ok(payService.mockNotify(req));
    }

    @PostMapping("/refunds")
@RequiresPermission("pay:payment:refund")
    public R<PayApiDtos.RefundVO> refund(@RequestBody PayApiDtos.RefundReq req) {
        UserContext ctx = UserContextHolder.require();
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        if (req.getRequestId() == null || req.getRequestId().trim().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请提供唯一退款请求号 requestId");
        }
        return R.ok(payService.refund(ctx, req));
    }
}
