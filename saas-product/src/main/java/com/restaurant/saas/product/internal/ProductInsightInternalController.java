package com.restaurant.saas.product.internal;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.product.service.ProductInsightService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 供 saas-insight 调用的商品目录内部接口（/internal/product/insight/**，网关不转发，X-Internal-Token 保护）。 */
@RestController
@RequestMapping("/internal/product/insight")
public class ProductInsightInternalController {

    private final ProductInsightService insightService;

    public ProductInsightInternalController(ProductInsightService insightService) {
        this.insightService = insightService;
    }

    @GetMapping("/catalog")
    public InsightApiDtos.ProductCatalog catalog(@RequestParam("tenantId") Long tenantId,
                                                 @RequestParam(value = "storeIds", required = false) List<Long> storeIds) {
        return insightService.catalog(tenantId, storeIds);
    }
}
