package com.restaurant.saas.trade.internal;

import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.trade.service.OrderService;
import com.restaurant.saas.trade.service.RedeemCodeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 供 pay / marketing 调用的内部接口（/internal/trade/**，网关不转发）。 */
@RestController
@RequestMapping("/internal/trade")
public class TradeInternalController {

    private final OrderService orderService;
    private final RedeemCodeService redeemCodeService;

    public TradeInternalController(OrderService orderService, RedeemCodeService redeemCodeService) {
        this.orderService = orderService;
        this.redeemCodeService = redeemCodeService;
    }

    @PostMapping("/orders/{orderNo}/paid")
    public TradeApiDtos.PaidResp orderPaid(@PathVariable("orderNo") String orderNo,
                                           @RequestBody TradeApiDtos.PaidReq req) {
        return orderService.orderPaid(orderNo, req);
    }

    @PostMapping("/redeem-codes")
    public TradeApiDtos.RedeemCodeVO createRedeemCode(@RequestBody TradeApiDtos.RedeemCodeCreateReq req) {
        return redeemCodeService.create(req);
    }

    /** 订单只读摘要（AI 客服查订单工具；网关不转发 /internal/**）。 */
    @GetMapping("/orders/{orderNo}")
    public TradeApiDtos.OrderBrief orderBrief(@PathVariable("orderNo") String orderNo,
                                              @RequestParam("tenantId") Long tenantId) {
        return orderService.internalBrief(tenantId, orderNo);
    }
}
