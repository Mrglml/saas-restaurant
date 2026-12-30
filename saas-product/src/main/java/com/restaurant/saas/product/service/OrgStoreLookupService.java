package com.restaurant.saas.product.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 通过 Feign 查 saas-org 校验门店归属与数据范围（ALL/BRAND/STORE）。 */
@Service
public class OrgStoreLookupService {
    private static final Logger log = LoggerFactory.getLogger(OrgStoreLookupService.class);

    private final OrgFeignClient orgFeignClient;

    public OrgStoreLookupService(OrgFeignClient orgFeignClient) {
        this.orgFeignClient = orgFeignClient;
    }

    /** 门店必须存在且属于当前租户；org 不可用抛 50301。 */
    public OrgStoreDTO requireStore(Long tenantId, Long storeId) {
        try {
            OrgStoreDTO store = orgFeignClient.getStore(storeId);
            if (store == null || store.getTenantId() == null || !store.getTenantId().equals(tenantId)) {
                throw new BizException(ErrorCode.NOT_FOUND, "门店不存在: " + storeId);
            }
            return store;
        } catch (BizException e) {
            throw e;
        } catch (feign.FeignException e) {
            if (e.status() == 404) {
                throw new BizException(ErrorCode.NOT_FOUND, "门店不存在: " + storeId);
            }
            log.error("查询门店失败 storeId={}", storeId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        } catch (Exception e) {
            log.error("查询门店失败 storeId={}", storeId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        }
    }

    /** 校验当前用户是否有该门店的数据范围。 */
    public void checkStoreAccess(UserContext ctx, Long storeId) {
        if ("ALL".equals(ctx.getDataScope())) {
            requireStore(ctx.getTenantId(), storeId);
            return;
        }
        if ("BRAND".equals(ctx.getDataScope())) {
            OrgStoreDTO store = requireStore(ctx.getTenantId(), storeId);
            if (ctx.getBrandId() != null && ctx.getBrandId().equals(store.getBrandId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId)) return;
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    /** 品牌下门店 ID 列表（BRAND 视角过滤门店自建商品用）；组织服务异常抛 50301，避免静默漏/放宽。 */
    public List<Long> listStoreIdsByBrand(UserContext ctx, Long brandId) {
        if (brandId == null || brandId <= 0) return new ArrayList<>();
        try {
            List<OrgStoreDTO> list = orgFeignClient.listStores(null, brandId);
            List<Long> ids = new ArrayList<>();
            if (list != null) {
                for (OrgStoreDTO s : list) {
                    if (ctx.getTenantId().equals(s.getTenantId()) && brandId.equals(s.getBrandId())) ids.add(s.getId());
                }
            }
            return ids;
        } catch (Exception e) {
            log.error("查询品牌门店失败 brandId={}", brandId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        }
    }

    public List<OrgStoreDTO> listStoresByIds(Long tenantId, Collection<Long> ids) {
        try {
            List<OrgStoreDTO> list = orgFeignClient.listStores(new ArrayList<>(ids), null);
            List<OrgStoreDTO> out = new ArrayList<>();
            if (list != null) {
                for (OrgStoreDTO s : list) {
                    if (tenantId.equals(s.getTenantId())) out.add(s);
                }
            }
            return out;
        } catch (Exception e) {
            log.error("批量查询门店失败 ids={}", ids, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用");
        }
    }

    public Long singleStore(Long tenantId) {
        List<OrgStoreDTO> stores = orgFeignClient.listStores(null, null);
        Long id = null;
        if (stores != null) for (OrgStoreDTO store : stores) {
            if (!tenantId.equals(store.getTenantId())) continue;
            if (id != null) throw new BizException(ErrorCode.BAD_REQUEST, "单店商户存在多家门店，请核对组织配置");
            id = store.getId();
        }
        if (id == null) throw new BizException(ErrorCode.BAD_REQUEST, "请先配置经营门店");
        return id;
    }
}
