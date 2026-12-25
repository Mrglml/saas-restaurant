package com.restaurant.saas.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.entity.ProdProductStore;
import com.restaurant.saas.product.mapper.ProdProductMapper;
import com.restaurant.saas.product.mapper.ProdProductStoreMapper;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 经营洞察 · 商品目录规模（供 saas-insight 内部调用，只读）：用于与交易侧「有销售商品数」组合计算动销率。
 * 口径：在售 = status=1；租户在售商品数取 prod_product，门店在售商品数取 prod_product_store（按门店过滤）。
 */
@Service
public class ProductInsightService {

    private final ProdProductMapper productMapper;
    private final ProdProductStoreMapper storeProductMapper;

    public ProductInsightService(ProdProductMapper productMapper, ProdProductStoreMapper storeProductMapper) {
        this.productMapper = productMapper;
        this.storeProductMapper = storeProductMapper;
    }

    public InsightApiDtos.ProductCatalog catalog(Long tenantId, List<Long> storeIds) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        InsightApiDtos.ProductCatalog vo = new InsightApiDtos.ProductCatalog();
        Integer products = productMapper.selectCount(new LambdaQueryWrapper<ProdProduct>()
                .eq(ProdProduct::getTenantId, tenantId)
                .eq(ProdProduct::getStatus, 1));
        vo.setOnSaleProductCount(products == null ? 0 : products);
        if (storeIds != null && !storeIds.isEmpty()) {
            Integer storeProducts = storeProductMapper.selectCount(new LambdaQueryWrapper<ProdProductStore>()
                    .eq(ProdProductStore::getTenantId, tenantId)
                    .eq(ProdProductStore::getStatus, 1)
                    .in(ProdProductStore::getStoreId, storeIds));
            vo.setOnSaleStoreProductCount(storeProducts == null ? 0 : storeProducts);
        }
        return vo;
    }
}
