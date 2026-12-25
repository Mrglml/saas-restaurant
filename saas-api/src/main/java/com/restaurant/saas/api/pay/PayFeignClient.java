package com.restaurant.saas.api.pay;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** trade 调用 saas-pay 的内部接口。 */
@FeignClient(name = "saas-pay", url = "${saas.pay.url:http://localhost:8109}", path = "/internal/pay")
public interface PayFeignClient {

    @PostMapping("/payments")
    PayApiDtos.PaymentVO createPayment(@RequestBody PayApiDtos.PaymentCreateReq req);

    @PostMapping("/payments/{payNo}/close")
    PayApiDtos.PaymentVO closePayment(@PathVariable("payNo") String payNo,
                                      @RequestBody PayApiDtos.PaymentCreateReq req);

    /** C 端扫码点餐：模拟支付成功（渠道直连成功，金额与支付单不一致返回 40903）。 */
    @PostMapping("/payments/{payNo}/mock-pay")
    PayApiDtos.PaymentVO mockPay(@PathVariable("payNo") String payNo,
                                 @RequestBody PayApiDtos.MockPayReq req);

    @PostMapping("/refunds")
    PayApiDtos.RefundVO refund(@RequestBody PayApiDtos.RefundReq req);
}
