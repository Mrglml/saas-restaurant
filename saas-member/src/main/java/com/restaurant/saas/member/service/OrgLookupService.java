package com.restaurant.saas.member.service;

import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 通过 Feign 查 saas-org 的门店/品牌归属；只读查询降级容忍，强依赖场景抛 50301。 */
@Service
public class OrgLookupService {
    private static final Logger log = LoggerFactory.getLogger(OrgLookupService.class);

    private final OrgFeignClient orgFeignClient;

    public OrgLookupService(OrgFeignClient orgFeignClient) {
        this.orgFeignClient = orgFeignClient;
    }

    /** 查询失败返回 null（调用方按上层/显式范围降级）。 */
    public OrgStoreDTO findStore(Long storeId) {
        if (storeId == null) return null;
        try {
            return orgFeignClient.getStore(storeId);
        } catch (Exception e) {
            log.warn("查询门店失败 storeId={} err={}", storeId, e.getMessage());
            return null;
        }
    }

    public Long brandIdOfStore(Long tenantId, Long storeId) {
        OrgStoreDTO store = findStore(storeId);
        if (store == null || tenantId == null || !tenantId.equals(store.getTenantId())) return null;
        return store.getBrandId();
    }

    /** 强制下发 BRAND 层需要该品牌下全部门店；org 不可用时直接 50301，避免漏删门店覆盖。 */
    public List<Long> requireStoreIdsOfBrand(Long tenantId, Long brandId) {
        try {
            List<OrgStoreDTO> list = orgFeignClient.listStores(null, brandId);
            List<Long> ids = new ArrayList<>();
            if (list != null) {
                for (OrgStoreDTO s : list) {
                    if (tenantId != null && tenantId.equals(s.getTenantId())) ids.add(s.getId());
                }
            }
            return ids;
        } catch (Exception e) {
            log.error("查询品牌门店失败 brandId={}", brandId, e);
            throw new BizException(ErrorCode.SERVICE_BUSY, "组织服务不可用，无法解析品牌下门店");
        }
    }

    public List<OrgStoreDTO> listStoresSafe(Long tenantId, List<Long> ids, Long brandId) {
        try {
            List<OrgStoreDTO> list = orgFeignClient.listStores(ids, brandId);
            if (list == null) return Collections.emptyList();
            List<OrgStoreDTO> out = new ArrayList<>();
            for (OrgStoreDTO s : list) {
                if (tenantId == null || tenantId.equals(s.getTenantId())) out.add(s);
            }
            return out;
        } catch (Exception e) {
            log.warn("批量查询门店失败 err={}", e.getMessage());
            return Collections.emptyList();
        }
    }
}
