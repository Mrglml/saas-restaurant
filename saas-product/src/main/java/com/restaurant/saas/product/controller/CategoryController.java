package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdCategory;
import com.restaurant.saas.product.service.CategoryService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/product/categories")
public class CategoryController {

    private final CategoryService categoryService;

    public CategoryController(CategoryService categoryService) {
        this.categoryService = categoryService;
    }

    @GetMapping
@RequiresPermission("product:category:list")
    public R<List<ProductDtos.CategoryNode>> tree() {
        return R.ok(categoryService.tree(UserContextHolder.require()));
    }

    @PostMapping
@RequiresPermission("product:category:write")
    public R<ProdCategory> create(@RequestBody ProdCategory req) {
        return R.ok(categoryService.create(UserContextHolder.require(), req));
    }

    @PutMapping("/{id}")
@RequiresPermission("product:category:write")
    public R<ProdCategory> update(@PathVariable("id") Long id, @RequestBody ProdCategory req) {
        return R.ok(categoryService.update(UserContextHolder.require(), id, req));
    }

    @DeleteMapping("/{id}")
@RequiresPermission("product:category:write")
    public R<Boolean> delete(@PathVariable("id") Long id) {
        categoryService.delete(UserContextHolder.require(), id);
        return R.ok(true);
    }
}
