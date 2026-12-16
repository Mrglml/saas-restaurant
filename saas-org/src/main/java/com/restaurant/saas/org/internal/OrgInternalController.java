package com.restaurant.saas.org.internal;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.org.entity.OrgStore;
import com.restaurant.saas.org.mapper.OrgStoreMapper;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 供其他服务 Feign 查询门店归属/品牌。 */
@RestController
@RequestMapping("/internal/org")
public class OrgInternalController {

    private final OrgStoreMapper storeMapper;

    public OrgInternalController(OrgStoreMapper storeMapper) {
        this.storeMapper = storeMapper;
    }

    @GetMapping("/stores/{id}")
    public OrgStore getStore(@PathVariable("id") Long id) {
        OrgStore store = storeMapper.selectById(id);
        if (store == null) throw new BizException(ErrorCode.NOT_FOUND, "门店不存在");
        return store;
    }

    /** ids 或 brandId 过滤门店（member 解析品牌层规则、product 校验铺货范围用）。 */
    @GetMapping("/stores")
    public List<OrgStore> listStores(@RequestParam(value = "ids", required = false) List<Long> ids,
                                     @RequestParam(value = "brandId", required = false) Long brandId) {
        LambdaQueryWrapper<OrgStore> qw = new LambdaQueryWrapper<OrgStore>().orderByAsc(OrgStore::getId);
        if (ids != null && !ids.isEmpty()) qw.in(OrgStore::getId, ids);
        if (brandId != null) qw.eq(OrgStore::getBrandId, brandId);
        return storeMapper.selectList(qw);
    }
}
