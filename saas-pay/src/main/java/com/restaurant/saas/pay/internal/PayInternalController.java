package com.restaurant.saas.pay.internal;

import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.pay.service.PayService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 供 trade 调用的内部接口（/internal/pay/**，网关不转发）。 */
@RestController
@RequestMapping("/internal/pay")
public class PayInternalController {

    private final PayService payService;

    public PayInternalController(PayService payService) {
        this.payService = payService;
    }

    @PostMapping("/payments")
    public PayApiDtos.PaymentVO createPayment(@RequestBody PayApiDtos.PaymentCreateReq req) {
        return payService.createPayment(req);
    }

    @PostMapping("/payments/{payNo}/close")
    public PayApiDtos.PaymentVO closePayment(@PathVariable("payNo") String payNo,
                                             @RequestBody PayApiDtos.PaymentCreateReq req) {
        return payService.closePayment(payNo, req);
    }

    /** C 端扫码点餐模拟支付成功（仅供 trade 内部调用）。 */
    @PostMapping("/payments/{payNo}/mock-pay")
    public PayApiDtos.PaymentVO mockPay(@PathVariable("payNo") String payNo,
                                        @RequestBody PayApiDtos.MockPayReq req) {
        if (req == null) throw new com.restaurant.saas.common.exception.BizException(
                com.restaurant.saas.common.result.ErrorCode.BAD_REQUEST, "请求体不能为空");
        return payService.mockPay(req.getTenantId(), payNo, req.getAmount());
    }

    @PostMapping("/refunds")
    public PayApiDtos.RefundVO refund(@RequestBody PayApiDtos.RefundReq req) {
        return payService.refund(req);
    }
}
