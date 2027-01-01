package com.restaurant.saas.product.internal;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.product.service.ProductInsightService;
import org.springframework.jdbc.core.JdbcTemplate;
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

    private final JdbcTemplate db;

    public ProductInsightInternalController(ProductInsightService insightService, JdbcTemplate db) {
        this.insightService = insightService;
        this.db = db;
    }

    // 配方写入之前先取消免校验资格，失败时保持保守状态。
    @org.springframework.web.bind.annotation.PostMapping("/require-supply")
    public Boolean requireSupply(@RequestParam("tenantId") long tenantId,@RequestParam("storeId") long storeId) {
        db.update("INSERT INTO prod_supply_policy(tenant_id,store_id,required,revision) VALUES(?,?,1,1) "
                +"ON DUPLICATE KEY UPDATE required=1,revision=revision+1",tenantId,storeId);
        return true;
    }

    @GetMapping("/recipe-products")
    public List<java.util.Map<String,Object>> recipeProducts(@RequestParam("tenantId") long tenantId, @RequestParam("storeId") long storeId) {
        return db.queryForList("SELECT p.id,COALESCE(NULLIF(s.local_name,''),p.name) name"
                +" FROM prod_product_store s JOIN prod_product p ON p.id=s.product_id AND p.tenant_id=s.tenant_id"
                +" WHERE s.tenant_id=? AND s.store_id=? ORDER BY p.id",tenantId,storeId);
    }

    @GetMapping("/catalog")
    public InsightApiDtos.ProductCatalog catalog(@RequestParam("tenantId") Long tenantId,
                                                 @RequestParam(value = "storeIds", required = false) List<Long> storeIds) {
        return insightService.catalog(tenantId, storeIds);
    }
}
