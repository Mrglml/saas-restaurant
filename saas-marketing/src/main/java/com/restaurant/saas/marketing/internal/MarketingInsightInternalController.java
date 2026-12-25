package com.restaurant.saas.marketing.internal;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.marketing.service.MarketingInsightService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 供 saas-insight 调用的券效果内部接口（/internal/marketing/insight/**，网关不转发，X-Internal-Token 保护）。 */
@RestController
@RequestMapping("/internal/marketing/insight")
public class MarketingInsightInternalController {

    private final MarketingInsightService insightService;

    public MarketingInsightInternalController(MarketingInsightService insightService) {
        this.insightService = insightService;
    }

    @GetMapping("/coupon-effect")
    public InsightApiDtos.CouponEffect couponEffect(@RequestParam("tenantId") Long tenantId,
                                                    @RequestParam("from") String from,
                                                    @RequestParam("to") String to,
                                                    @RequestParam(value = "dataScope", defaultValue = "ALL") String dataScope,
                                                    @RequestParam(value = "brandId", required = false) Long brandId,
                                                    @RequestParam(value = "storeIds", required = false) List<Long> storeIds) {
        return insightService.couponEffect(tenantId, from, to, dataScope, brandId, storeIds);
    }
}
