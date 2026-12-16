package com.restaurant.saas.product.internal;

import com.restaurant.saas.product.dto.InternalDtos;
import com.restaurant.saas.product.service.ProductService;
import com.restaurant.saas.product.service.StoreProductService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 供 trade/marketing 调用的内部接口（/internal/product/**，网关不转发）。 */
@RestController
@RequestMapping("/internal/product")
public class ProductInternalController {

    private final ProductService productService;
    private final StoreProductService storeProductService;

    public ProductInternalController(ProductService productService, StoreProductService storeProductService) {
        this.productService = productService;
        this.storeProductService = storeProductService;
    }

    @PostMapping("/price-batch")
    public List<InternalDtos.PriceBatchItemVO> priceBatch(@RequestBody InternalDtos.PriceBatchReq req) {
        return productService.priceBatch(req);
    }

    @PostMapping("/stock/reserve")
    public InternalDtos.StockOpVO reserve(@RequestBody InternalDtos.StockOpReq req) {
        return storeProductService.reserve(req);
    }

    @PostMapping("/stock/release")
    public InternalDtos.StockOpVO release(@RequestBody InternalDtos.StockOpReq req) {
        return storeProductService.release(req);
    }

    @PostMapping("/stock/settle")
    public InternalDtos.StockOpVO settle(@RequestBody InternalDtos.StockOpReq req) {
        return storeProductService.settle(req);
    }
}
