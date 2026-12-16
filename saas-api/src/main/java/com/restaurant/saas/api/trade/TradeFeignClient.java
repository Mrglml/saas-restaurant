package com.restaurant.saas.api.trade;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** pay / marketing 调用 saas-trade 的内部接口。 */
@FeignClient(name = "saas-trade", url = "${saas.trade.url:http://localhost:8108}", path = "/internal/trade")
public interface TradeFeignClient {

    @PostMapping("/orders/{orderNo}/paid")
    TradeApiDtos.PaidResp orderPaid(@PathVariable("orderNo") String orderNo,
                                    @RequestBody TradeApiDtos.PaidReq req);

    @PostMapping("/redeem-codes")
    TradeApiDtos.RedeemCodeVO createRedeemCode(@RequestBody TradeApiDtos.RedeemCodeCreateReq req);
}
