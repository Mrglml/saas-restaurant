package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.service.StoreProductService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 门店商品：列表（生效价/来源/库存）、改价、上下架、自建商品、库存。 */
@RestController
@RequestMapping("/api/product/stores/{storeId}")
public class StoreProductController {

    private final StoreProductService storeProductService;

    public StoreProductController(StoreProductService storeProductService) {
        this.storeProductService = storeProductService;
    }

    @GetMapping("/products")
@RequiresPermission("product:store:list")
    public R<List<ProductDtos.StoreProductVO>> list(@PathVariable("storeId") Long storeId,
                                                    @RequestParam(required = false) String keyword,
                                                    @RequestParam(required = false) Long categoryId,
                                                    @RequestParam(required = false) Integer status) {
        return R.ok(storeProductService.list(UserContextHolder.require(), storeId, keyword, categoryId, status));
    }

    @PostMapping("/products")
@RequiresPermission("product:store:write")
    public R<ProductDtos.StoreProductVO> createSelf(@PathVariable("storeId") Long storeId,
                                                    @RequestBody ProductDtos.ProductReq req) {
        return R.ok(storeProductService.createSelf(UserContextHolder.require(), storeId, req));
    }

    @PutMapping("/products/{productId}/price")
@RequiresPermission("product:store:write")
    public R<ProductDtos.StoreProductVO> updatePrice(@PathVariable("storeId") Long storeId,
                                                     @PathVariable("productId") Long productId,
                                                     @RequestBody ProductDtos.PriceReq req) {
        return R.ok(storeProductService.updatePrice(UserContextHolder.require(), storeId, productId, req));
    }

    @PutMapping("/products/{productId}/status")
@RequiresPermission("product:store:write")
    public R<ProductDtos.StoreProductVO> updateStatus(@PathVariable("storeId") Long storeId,
                                                      @PathVariable("productId") Long productId,
                                                      @RequestBody ProductDtos.StatusReq req) {
        return R.ok(storeProductService.updateStatus(UserContextHolder.require(), storeId, productId, req));
    }

    @GetMapping("/stock")
@RequiresPermission("product:store:list")
    public R<ProductDtos.StockVO> getStock(@PathVariable("storeId") Long storeId,
                                           @RequestParam Long productId,
                                           @RequestParam(required = false) Long skuId) {
        return R.ok(storeProductService.getStock(UserContextHolder.require(), storeId, productId, skuId));
    }

    @PutMapping("/stock")
@RequiresPermission("product:store:write")
    public R<ProductDtos.StockVO> setStock(@PathVariable("storeId") Long storeId,
                                           @RequestParam Long productId,
                                           @RequestParam(required = false) Long skuId,
                                           @RequestBody ProductDtos.StockReq req) {
        return R.ok(storeProductService.setStock(UserContextHolder.require(), storeId, productId, skuId, req));
    }

    @PutMapping("/products/{productId}/variant")
    @RequiresPermission("product:store:write")
    public R<Boolean> updateVariant(@PathVariable("storeId") Long storeId, @PathVariable("productId") Long productId,
                                    @RequestBody ProductDtos.Variant variant) {
        storeProductService.updateVariant(UserContextHolder.require(), storeId, productId, variant);
        return R.ok(true);
    }

    @PutMapping("/products/{productId}/settings")
    @RequiresPermission("product:store:write")
    public R<Boolean> settings(@PathVariable("storeId") Long store, @PathVariable("productId") Long product,
                               @RequestBody ProductDtos.StoreSettings settings) {
        storeProductService.saveSettings(UserContextHolder.require(), store, product, settings);
        return R.ok(true);
    }
}
