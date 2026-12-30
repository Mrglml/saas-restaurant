package com.restaurant.saas.trade.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 通过 Feign 查 saas-org：门店归属校验（trade 下单/核销）。 */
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

    /** 取某品牌下的门店 ID（桌台列表按品牌范围收敛用）。 */
    public java.util.List<Long> listStoreIdsByBrand(Long tenantId, Long brandId) {
        java.util.List<Long> ids = new java.util.ArrayList<>();
        if (tenantId == null || brandId == null) return ids;
        try {
            java.util.List<OrgStoreDTO> stores = orgFeignClient.listStores(null, brandId);
            if (stores != null) {
                for (OrgStoreDTO s : stores) {
                    if (s != null && tenantId.equals(s.getTenantId()) && brandId.equals(s.getBrandId())
                            && s.getId() != null) {
                        ids.add(s.getId());
                    }
                }
            }
            return ids;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.error("查询品牌门店失败 brandId={}", brandId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        }
    }

    /** 校验当前用户是否能操作该门店（ALL/BRAND/STORE）。 */
    public OrgStoreDTO checkStoreAccess(UserContext ctx, Long storeId) {
        OrgStoreDTO store = requireStore(ctx.getTenantId(), storeId);
        if ("ALL".equals(ctx.getDataScope())) return store;
        if ("BRAND".equals(ctx.getDataScope())) {
            if (ctx.getBrandId() != null && ctx.getBrandId().equals(store.getBrandId())) return store;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId)) return store;
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    public OrgStoreDTO requireOpen(Long tenant, Long storeId) {
        OrgStoreDTO store = requireStore(tenant, storeId);
        if (Integer.valueOf(0).equals(store.getBusinessStatus()) || Integer.valueOf(0).equals(store.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST,"门店已打烊，暂不可下单");
        }
        return store;
    }
}
