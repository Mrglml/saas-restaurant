package com.restaurant.saas.api.product;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/** trade / marketing 调用 saas-product 的内部接口。 */
@FeignClient(name = "saas-product", url = "${saas.product.url:http://localhost:8106}", path = "/internal/product")
public interface ProductFeignClient {

    @PostMapping("/price-batch")
    List<ProductApiDtos.PriceItem> priceBatch(@RequestBody ProductApiDtos.PriceBatchReq req);

    @PostMapping("/stock/reserve")
    ProductApiDtos.StockOpResult reserve(@RequestBody ProductApiDtos.StockOpReq req);

    @PostMapping("/stock/release")
    ProductApiDtos.StockOpResult release(@RequestBody ProductApiDtos.StockOpReq req);

    @PostMapping("/stock/settle")
    ProductApiDtos.StockOpResult settle(@RequestBody ProductApiDtos.StockOpReq req);
}
