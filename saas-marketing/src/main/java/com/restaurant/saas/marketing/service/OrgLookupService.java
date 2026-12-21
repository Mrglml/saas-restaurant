package com.restaurant.saas.marketing.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/** 通过 Feign 查 saas-org：门店归属/品牌/数据范围校验。 */
@Service
public class OrgLookupService {
    private static final Logger log = LoggerFactory.getLogger(OrgLookupService.class);

    private final OrgFeignClient orgFeignClient;

    public OrgLookupService(OrgFeignClient orgFeignClient) {
        this.orgFeignClient = orgFeignClient;
    }

    public OrgStoreDTO requireStore(Long tenantId, Long storeId) {
        if (storeId == null) throw new BizException(ErrorCode.BAD_REQUEST, "storeId 不能为空");
        try {
            OrgStoreDTO store = orgFeignClient.getStore(storeId);
            if (store == null || store.getTenantId() == null || !store.getTenantId().equals(tenantId)) {
                throw new BizException(ErrorCode.NOT_FOUND, "门店不存在: " + storeId);
            }
            return store;
        } catch (BizException e) {
            throw e;
        } catch (feign.FeignException e) {
            if (e.status() == 404) throw new BizException(ErrorCode.NOT_FOUND, "门店不存在: " + storeId);
            log.error("查询门店失败 storeId={}", storeId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        } catch (Exception e) {
            log.error("查询门店失败 storeId={}", storeId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        }
    }

    /** 校验当前用户是否能操作该门店（ALL/BRAND/STORE）。 */
    public OrgStoreDTO checkStoreAccess(UserContext ctx, Long storeId) {
        if ("ALL".equals(ctx.getDataScope())) return requireStore(ctx.getTenantId(), storeId);
        OrgStoreDTO store = requireStore(ctx.getTenantId(), storeId);
        if ("BRAND".equals(ctx.getDataScope())) {
            if (ctx.getBrandId() != null && ctx.getBrandId().equals(store.getBrandId())) return store;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId)) return store;
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    public List<OrgStoreDTO> listStoresByIds(Long tenantId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) return java.util.Collections.emptyList();
        try {
            List<OrgStoreDTO> list = orgFeignClient.listStores(ids, null);
            return list == null ? java.util.Collections.emptyList() : list;
        } catch (Exception e) {
            log.error("批量查询门店失败 ids={}", ids, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        }
    }

    /** 品牌下门店 ID（列表数据范围收敛用；org 异常时返回空，仅保留品牌级活动，避免越权）。 */
    public List<Long> storeIdsOfBrand(Long tenantId, Long brandId) {
        if (brandId == null) return java.util.Collections.emptyList();
        try {
            List<OrgStoreDTO> list = orgFeignClient.listStores(null, brandId);
            List<Long> ids = new java.util.ArrayList<>();
            if (list != null) {
                for (OrgStoreDTO s : list) {
                    if (s.getId() != null && (tenantId == null || tenantId.equals(s.getTenantId()))) ids.add(s.getId());
                }
            }
            return ids;
        } catch (Exception e) {
            log.warn("查询品牌门店失败 brandId={} err={}", brandId, e.getMessage());
            return java.util.Collections.emptyList();
        }
    }
}
