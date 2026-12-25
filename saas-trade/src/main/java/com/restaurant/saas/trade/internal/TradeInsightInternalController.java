package com.restaurant.saas.trade.internal;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.trade.service.TradeInsightService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 供 saas-insight 调用的经营洞察内部接口（/internal/trade/insight/**，网关不转发，X-Internal-Token 保护）。 */
@RestController
@RequestMapping("/internal/trade/insight")
public class TradeInsightInternalController {

    private final TradeInsightService insightService;

    public TradeInsightInternalController(TradeInsightService insightService) {
        this.insightService = insightService;
    }

    @GetMapping("/report")
    public InsightApiDtos.TradeReport report(@RequestParam("tenantId") Long tenantId,
                                             @RequestParam("from") String from,
                                             @RequestParam("to") String to,
                                             @RequestParam(value = "dataScope", defaultValue = "ALL") String dataScope,
                                             @RequestParam(value = "brandId", required = false) Long brandId,
                                             @RequestParam(value = "storeIds", required = false) List<Long> storeIds) {
        return insightService.report(tenantId, from, to, dataScope, brandId, storeIds);
    }
}
