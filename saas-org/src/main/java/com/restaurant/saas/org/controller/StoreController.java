package com.restaurant.saas.org.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.org.entity.OrgStore;
import com.restaurant.saas.org.mapper.OrgStoreMapper;
import com.restaurant.saas.org.service.DataScopeService;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

@RestController
@RequestMapping("/api/org/stores")
public class StoreController {

    private final OrgStoreMapper storeMapper;
    private final DataScopeService dataScopeService;

    public StoreController(OrgStoreMapper storeMapper, DataScopeService dataScopeService) {
        this.storeMapper = storeMapper;
        this.dataScopeService = dataScopeService;
    }

    @GetMapping
@RequiresPermission("org:store:list")
    public R<List<OrgStore>> list(@RequestParam(required = false) Long brandId,
                                  @RequestParam(required = false) String keyword) {
        UserContext ctx = UserContextHolder.require();
        LambdaQueryWrapper<OrgStore> qw = new LambdaQueryWrapper<OrgStore>().orderByAsc(OrgStore::getId);
        dataScopeService.applyStoreScope(qw, ctx);
        if (brandId != null) qw.eq(OrgStore::getBrandId, brandId);
        if (StringUtils.hasText(keyword)) {
            qw.and(w -> w.like(OrgStore::getName, keyword).or().like(OrgStore::getCode, keyword));
        }
        return R.ok(storeMapper.selectList(qw));
    }

    @GetMapping("/{id}")
@RequiresPermission("org:store:list")
    public R<OrgStore> detail(@PathVariable("id") Long id) {
        UserContext ctx = UserContextHolder.require();
        OrgStore store = storeMapper.selectById(id);
        if (store == null || !ctx.getTenantId().equals(store.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "门店不存在");
        }
        if (!dataScopeService.canAccessStore(id, ctx)) {
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        return R.ok(store);
    }
}
