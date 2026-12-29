package com.restaurant.saas.trade.controller;

import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.trade.dto.CustomerDtos;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.service.CustomerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * C 端扫码点餐接口（/api/c/**）：网关放行并由网关剥离后台身份头，接口内以 C 会话令牌（Authorization: Bearer）鉴权。
 * 无后台权限点要求；所有写路径只作用于 C 会话绑定的门店/桌台。
 */
@RestController
@RequestMapping("/api/c")
public class CustomerController {

    private final CustomerService customerService;

    public CustomerController(CustomerService customerService) {
        this.customerService = customerService;
    }

    /** 扫桌贴二维码：换取 C 会话令牌（可携带同桌旧会话令牌以沿用会员身份）。 */
    @PostMapping("/scan")
    public R<CustomerDtos.SessionVO> scan(@RequestHeader(value = "Authorization", required = false) String auth,
                                          @RequestBody(required = false) CustomerDtos.ScanReq req) {
        return R.ok(customerService.scan(req == null ? null : req.getToken(), auth));
    }

    @GetMapping("/me")
    public R<CustomerDtos.SessionVO> me(@RequestHeader(value = "Authorization", required = false) String auth) {
        return R.ok(customerService.me(auth));
    }

    @PostMapping("/member/code")
    public R<Boolean> sendCode(@RequestHeader(value = "Authorization", required = false) String auth,
                               @RequestBody CustomerDtos.MemberLoginReq req) {
        customerService.sendCode(auth, req);
        return R.ok(true);
    }
    @PostMapping("/member/login")
    public R<CustomerDtos.SessionVO> memberLogin(@RequestHeader(value = "Authorization", required = false) String auth,
                                                 @RequestBody CustomerDtos.MemberLoginReq req) {
        return R.ok(customerService.memberLogin(auth, req));
    }

    @GetMapping("/menu")
    public R<ProductApiDtos.MenuVO> menu(@RequestHeader(value = "Authorization", required = false) String auth) {
        return R.ok(customerService.menu(auth));
    }

    @PostMapping("/calculate")
    public R<TradeDtos.CalculateVO> calculate(@RequestHeader(value = "Authorization", required = false) String auth,
                                              @RequestBody CustomerDtos.CalculateReq req) {
        return R.ok(customerService.calculate(auth, req));
    }

    @PostMapping("/orders")
    public R<TradeDtos.OrderCreateVO> createOrder(@RequestHeader(value = "Authorization", required = false) String auth,
                                                  @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                                  @RequestBody CustomerDtos.OrderCreateReq req) {
        return R.ok(customerService.createOrder(auth, idempotencyKey, req));
    }

    @GetMapping("/orders/{orderNo}")
    public R<TradeDtos.OrderVO> getOrder(@RequestHeader(value = "Authorization", required = false) String auth,
                                         @PathVariable("orderNo") String orderNo) {
        return R.ok(customerService.getOrder(auth, orderNo));
    }

    @PostMapping("/orders/{orderNo}/pay")
    public R<TradeDtos.OrderVO> pay(@RequestHeader(value = "Authorization", required = false) String auth,
                                    @PathVariable("orderNo") String orderNo) {
        return R.ok(customerService.payOrder(auth, orderNo));
    }

    @PostMapping("/orders/{orderNo}/cancel")
    public R<TradeDtos.OrderVO> cancel(@RequestHeader(value = "Authorization", required = false) String auth,
                                       @PathVariable("orderNo") String orderNo) {
        return R.ok(customerService.cancelOrder(auth, orderNo));
    }
}
