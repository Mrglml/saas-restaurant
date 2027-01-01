package com.restaurant.saas.api.product;

import com.restaurant.saas.api.insight.InsightApiDtos;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** trade / marketing 调用 saas-product 的内部接口。 */
@FeignClient(name = "saas-product", url = "${saas.product.url:http://localhost:8106}", path = "/internal/product")
public interface ProductFeignClient {

    @org.springframework.web.bind.annotation.PostMapping("/insight/require-supply")
    Boolean requireSupply(@RequestParam("tenantId") long tenantId,@RequestParam("storeId") long storeId);

    @GetMapping("/insight/recipe-products")
    List<java.util.Map<String,Object>> recipeProducts(@RequestParam("tenantId") long tenantId, @RequestParam("storeId") long storeId);

    @PostMapping("/price-batch")
    List<ProductApiDtos.PriceItem> priceBatch(@RequestBody ProductApiDtos.PriceBatchReq req);

    @PostMapping("/stock/reserve")
    ProductApiDtos.StockOpResult reserve(@RequestBody ProductApiDtos.StockOpReq req);

    @PostMapping("/stock/release")
    ProductApiDtos.StockOpResult release(@RequestBody ProductApiDtos.StockOpReq req);

    @PostMapping("/stock/settle")
    ProductApiDtos.StockOpResult settle(@RequestBody ProductApiDtos.StockOpReq req);

    /** C 端扫码点餐菜单：门店在售分类 + 商品（生效价/规格/估清）。 */
    @GetMapping("/menu")
    ProductApiDtos.MenuVO menu(@RequestParam("tenantId") Long tenantId,
                               @RequestParam("storeId") Long storeId);

    /** 经营洞察：在售商品目录规模（租户在售 SPU 数 + 指定门店在售商品数）。 */
    @GetMapping("/insight/catalog")
    InsightApiDtos.ProductCatalog insightCatalog(@RequestParam("tenantId") Long tenantId,
                                                 @RequestParam(value = "storeIds", required = false) List<Long> storeIds);
}
