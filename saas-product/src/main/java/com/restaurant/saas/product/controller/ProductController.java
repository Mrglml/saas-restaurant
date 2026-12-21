package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.entity.ProdSku;
import com.restaurant.saas.product.service.ProductService;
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

/** 连锁商品中心（CRUD / 上下架 / 下发铺货 / SKU）。 */
@RestController
@RequestMapping("/api/product/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping
@RequiresPermission("product:product:list")
    public R<PageResult<ProdProduct>> page(@RequestParam(defaultValue = "1") long pageNum,
                                           @RequestParam(defaultValue = "10") long pageSize,
                                           @RequestParam(required = false) String keyword,
                                           @RequestParam(required = false) Long categoryId,
                                           @RequestParam(required = false) Integer status,
                                           @RequestParam(required = false) String source) {
        return R.ok(productService.page(UserContextHolder.require(), pageNum, pageSize, keyword, categoryId, status, source));
    }

    @GetMapping("/{id}")
@RequiresPermission("product:product:list")
    public R<ProductDtos.ProductDetailVO> detail(@PathVariable("id") Long id) {
        return R.ok(productService.detail(UserContextHolder.require(), id));
    }

    @PostMapping
@RequiresPermission("product:product:write")
    public R<ProductDtos.ProductDetailVO> create(@RequestBody ProductDtos.ProductReq req) {
        return R.ok(productService.create(UserContextHolder.require(), req));
    }

    @PutMapping("/{id}")
@RequiresPermission("product:product:write")
    public R<ProductDtos.ProductDetailVO> update(@PathVariable("id") Long id, @RequestBody ProductDtos.ProductReq req) {
        return R.ok(productService.update(UserContextHolder.require(), id, req));
    }

    @PutMapping("/{id}/status")
@RequiresPermission("product:product:write")
    public R<ProdProduct> updateStatus(@PathVariable("id") Long id, @RequestBody ProductDtos.StatusReq req) {
        return R.ok(productService.updateStatus(UserContextHolder.require(), id, req));
    }

    @PostMapping("/{id}/distribute")
@RequiresPermission("product:product:write")
    public R<ProductDtos.DistributeVO> distribute(@PathVariable("id") Long id,
                                                  @RequestBody ProductDtos.DistributeReq req) {
        return R.ok(productService.distribute(UserContextHolder.require(), id, req));
    }

    @GetMapping("/{id}/skus")
@RequiresPermission("product:product:list")
    public R<List<ProdSku>> listSkus(@PathVariable("id") Long id) {
        return R.ok(productService.listSkus(UserContextHolder.require(), id));
    }

    @PostMapping("/{id}/skus")
@RequiresPermission("product:product:write")
    public R<ProdSku> addSku(@PathVariable("id") Long id, @RequestBody ProductDtos.SkuReq req) {
        return R.ok(productService.addSku(UserContextHolder.require(), id, req));
    }

    @PutMapping("/{id}/skus/{skuId}")
@RequiresPermission("product:product:write")
    public R<ProdSku> updateSku(@PathVariable("id") Long id, @PathVariable("skuId") Long skuId,
                                @RequestBody ProductDtos.SkuReq req) {
        return R.ok(productService.updateSku(UserContextHolder.require(), id, skuId, req));
    }
}
