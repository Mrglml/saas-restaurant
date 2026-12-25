package com.restaurant.saas.member.internal;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.member.service.MemberInsightService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 供 saas-insight 调用的会员健康度内部接口（/internal/member/insight/**，网关不转发，X-Internal-Token 保护）。 */
@RestController
@RequestMapping("/internal/member/insight")
public class MemberInsightInternalController {

    private final MemberInsightService insightService;

    public MemberInsightInternalController(MemberInsightService insightService) {
        this.insightService = insightService;
    }

    @GetMapping("/health")
    public InsightApiDtos.MemberHealth health(@RequestParam("tenantId") Long tenantId,
                                              @RequestParam("from") String from,
                                              @RequestParam("to") String to,
                                              @RequestParam(value = "dataScope", defaultValue = "ALL") String dataScope,
                                              @RequestParam(value = "brandId", required = false) Long brandId,
                                              @RequestParam(value = "storeIds", required = false) List<Long> storeIds,
                                              @RequestParam(value = "dormantDays", defaultValue = "30") Integer dormantDays) {
        return insightService.health(tenantId, from, to, dataScope, brandId, storeIds, dormantDays);
    }
}
