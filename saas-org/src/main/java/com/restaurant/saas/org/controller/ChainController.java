package com.restaurant.saas.org.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.org.entity.OrgBrand;
import com.restaurant.saas.org.entity.OrgStore;
import com.restaurant.saas.org.mapper.OrgBrandMapper;
import com.restaurant.saas.org.mapper.OrgStoreMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/org")
public class ChainController {
    private final OrgBrandMapper brands;
    private final OrgStoreMapper stores;

    public ChainController(OrgBrandMapper brands, OrgStoreMapper stores) {
        this.brands = brands;
        this.stores = stores;
    }

    private Long headquarters() {
        UserContext user = UserContextHolder.require();
        if (!"CHAIN".equals(user.getTenantMode()) || !"ALL".equals(user.getDataScope())) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅连锁总部可维护组织");
        }
        return user.getTenantId();
    }

    private String text(String value, int max, String field) {
        if (value == null || value.trim().isEmpty() || value.trim().length() > max) {
            throw new BizException(ErrorCode.BAD_REQUEST, field + "必填且最多" + max + "个字符");
        }
        return value.trim();
    }

    @PostMapping("/brands")
    @RequiresPermission("org:brand:write")
    public R<Long> brand(@RequestBody OrgBrand input) {
        OrgBrand brand = new OrgBrand();
        brand.setTenantId(headquarters());
        brand.setName(text(input.getName(),64,"品牌名"));
        try {
            brands.insert(brand);
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST,"品牌名已存在");
        }
        return R.ok(brand.getId());
    }

    @PostMapping("/single-store")
    @RequiresPermission("org:store:write")
    public R<Long> initialize(@RequestBody OrgStore input) {
        UserContext user=UserContextHolder.require();
        if(!"SINGLE".equals(user.getTenantMode()) || !"ALL".equals(user.getDataScope())
                || !user.getRoleCodes().contains("CHAIN_ADMIN"))
            throw new BizException(ErrorCode.FORBIDDEN,"仅单店负责人可初始化");
        if(stores.selectCount(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<OrgStore>()
                .eq(OrgStore::getTenantId,user.getTenantId()))>0)
            throw new BizException(ErrorCode.BAD_REQUEST,"已存在门店");
        OrgStore store=new OrgStore();
        store.setTenantId(user.getTenantId());
        store.setName(text(input.getName(),64,"门店名"));
        // 固定编码依靠租户内唯一索引防止并发创建第二家门店。
        store.setCode("MAIN");
        store.setBusinessStatus(1);
        store.setBrandId(0L);
        try { stores.insert(store); }
        catch(DuplicateKeyException e){throw new BizException(ErrorCode.BAD_REQUEST,"门店已经初始化");}
        return R.ok(store.getId());
    }

    @PostMapping("/stores")
    @RequiresPermission("org:store:write")
    public R<Long> store(@RequestBody OrgStore input) {
        OrgStore store = new OrgStore();
        store.setTenantId(headquarters());
        store.setCode(text(input.getCode(),32,"门店编码"));
        store.setName(text(input.getName(),64,"门店名"));
        long id = input.getBrandId() == null ? 0L : input.getBrandId();
        if (id != 0) {
            OrgBrand brand = brands.selectById(id);
            if (brand == null || !store.getTenantId().equals(brand.getTenantId()) ||
                    !Integer.valueOf(1).equals(brand.getStatus())) {
                throw new BizException(ErrorCode.BAD_REQUEST,"品牌不可用");
            }
        }
        store.setBrandId(id);
        store.setBusinessStatus(0);
        try {
            stores.insert(store);
        } catch (DuplicateKeyException ex) {
            throw new BizException(ErrorCode.BAD_REQUEST,"门店编码已存在");
        }
        return R.ok(store.getId());
    }

    @PutMapping("/stores/{id}/business")
    @RequiresPermission("org:store:write")
    public R<Boolean> business(@PathVariable("id") Long id, @RequestParam("status") int status) {
        Long tenant = headquarters();
        OrgStore store = stores.selectById(id);
        if (store == null || !tenant.equals(store.getTenantId())) throw new BizException(ErrorCode.NOT_FOUND,"门店不存在");
        if (status != 0 && status != 1) throw new BizException(ErrorCode.BAD_REQUEST,"营业状态无效");
        OrgStore change = new OrgStore();
        change.setId(id);
        change.setBusinessStatus(status);
        return R.ok(stores.updateById(change) == 1);
    }
}
