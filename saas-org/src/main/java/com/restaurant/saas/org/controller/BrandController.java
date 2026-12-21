package com.restaurant.saas.org.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.org.entity.OrgBrand;
import com.restaurant.saas.org.mapper.OrgBrandMapper;
import com.restaurant.saas.org.service.DataScopeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/org/brands")
public class BrandController {

    private final OrgBrandMapper brandMapper;
    private final DataScopeService dataScopeService;

    public BrandController(OrgBrandMapper brandMapper, DataScopeService dataScopeService) {
        this.brandMapper = brandMapper;
        this.dataScopeService = dataScopeService;
    }

    @GetMapping
@RequiresPermission("org:brand:list")
    public R<List<OrgBrand>> list() {
        LambdaQueryWrapper<OrgBrand> qw = new LambdaQueryWrapper<OrgBrand>().orderByAsc(OrgBrand::getId);
        dataScopeService.applyBrandScope(qw, UserContextHolder.require());
        return R.ok(brandMapper.selectList(qw));
    }
}
