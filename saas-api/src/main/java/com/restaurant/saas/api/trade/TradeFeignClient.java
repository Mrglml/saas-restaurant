package com.restaurant.saas.api.trade;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/** pay / marketing 调用 saas-trade 的内部接口。 */
@FeignClient(name = "saas-trade", url = "${saas.trade.url:http://localhost:8108}", path = "/internal/trade")
public interface TradeFeignClient {

    @PostMapping("/orders/{orderNo}/paid")
    TradeApiDtos.PaidResp orderPaid(@PathVariable("orderNo") String orderNo,
                                    @RequestBody TradeApiDtos.PaidReq req);

    @PostMapping("/redeem-codes")
    TradeApiDtos.RedeemCodeVO createRedeemCode(@RequestBody TradeApiDtos.RedeemCodeCreateReq req);

    /** 订单只读摘要（租户内按订单号查询，供 AI 客服查订单工具使用）。 */
    @GetMapping("/orders/{orderNo}")
    TradeApiDtos.OrderBrief orderBrief(@PathVariable("orderNo") String orderNo,
                                       @RequestParam("tenantId") Long tenantId);
}
