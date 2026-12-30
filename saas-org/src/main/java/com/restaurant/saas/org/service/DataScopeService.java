package com.restaurant.saas.org.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.org.entity.OrgBrand;
import com.restaurant.saas.org.entity.OrgStore;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;

/** 按角色数据范围收敛查询：ALL 全租户 / BRAND 本品牌 / STORE|CUSTOM 指定门店。 */
@Service
public class DataScopeService {

    public void applyBrandScope(LambdaQueryWrapper<OrgBrand> qw, UserContext ctx) {
        qw.eq(OrgBrand::getTenantId, ctx.getTenantId());
        if ("ALL".equals(ctx.getDataScope())) return;
        if ("BRAND".equals(ctx.getDataScope())) {
            qw.eq(OrgBrand::getId, ctx.getBrandId() == null || ctx.getBrandId() <= 0 ? -1L : ctx.getBrandId());
            return;
        }
        qw.eq(OrgBrand::getId, -1L);
    }

    public void applyStoreScope(LambdaQueryWrapper<OrgStore> qw, UserContext ctx) {
        qw.eq(OrgStore::getTenantId, ctx.getTenantId());
        if ("ALL".equals(ctx.getDataScope())) return;
        if ("BRAND".equals(ctx.getDataScope())) {
            qw.eq(OrgStore::getBrandId, ctx.getBrandId() == null || ctx.getBrandId() <= 0 ? -1L : ctx.getBrandId());
            return;
        }
        if (CollectionUtils.isEmpty(ctx.getStoreIds())) {
            qw.eq(OrgStore::getId, -1L);
        } else {
            qw.in(OrgStore::getId, ctx.getStoreIds());
        }
    }

    public boolean canAccessStore(Long storeId, UserContext ctx) {
        if ("ALL".equals(ctx.getDataScope())) return true;
        if ("BRAND".equals(ctx.getDataScope())) {
            OrgStore store = storeMapper.selectById(storeId);
            return store != null && ctx.getTenantId().equals(store.getTenantId())
                    && ctx.getBrandId() != null && ctx.getBrandId() > 0 && ctx.getBrandId().equals(store.getBrandId());
        }
        return ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId);
    }

    private final com.restaurant.saas.org.mapper.OrgStoreMapper storeMapper;

    public DataScopeService(com.restaurant.saas.org.mapper.OrgStoreMapper storeMapper) {
        this.storeMapper = storeMapper;
    }
}
