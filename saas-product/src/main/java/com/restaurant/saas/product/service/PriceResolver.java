package com.restaurant.saas.product.service;

import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.entity.ProdProductStore;
import com.restaurant.saas.product.entity.ProdSku;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 生效价 = override ? sale_price : (SKU 价 ?? suggest_price)（docs/05 §3）。
 * 指定 skuId 时取该 SKU 价；否则取最低的有效 SKU 价，没有 SKU 用建议价。
 */
public final class PriceResolver {

    public static final String SOURCE_OVERRIDE = "OVERRIDE";
    public static final String SOURCE_SKU = "SKU";
    public static final String SOURCE_SUGGEST = "SUGGEST";

    private PriceResolver() {}

    public static Price resolve(ProdProduct product, ProdProductStore store, Long skuId, List<ProdSku> activeSkus) {
        if (store != null && store.getPriceOverride() != null && store.getPriceOverride() == 1) {
            return new Price(scale(store.getSalePrice()), SOURCE_OVERRIDE);
        }
        if (skuId != null && skuId > 0 && activeSkus != null) {
            for (ProdSku sku : activeSkus) {
                if (skuId.equals(sku.getId())) return new Price(scale(sku.getPrice()), SOURCE_SKU);
            }
        }
        BigDecimal min = null;
        if (activeSkus != null) {
            for (ProdSku sku : activeSkus) {
                if (sku.getPrice() == null) continue;
                if (min == null || sku.getPrice().compareTo(min) < 0) min = sku.getPrice();
            }
        }
        if (min != null) return new Price(scale(min), SOURCE_SKU);
        return new Price(scale(product.getSuggestPrice()), SOURCE_SUGGEST);
    }

    private static BigDecimal scale(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP) : v.setScale(2, RoundingMode.HALF_UP);
    }

    public static final class Price {
        private final BigDecimal price;
        private final String source;

        public Price(BigDecimal price, String source) {
            this.price = price;
            this.source = source;
        }

        public BigDecimal getPrice() { return price; }
        public String getSource() { return source; }
    }
}
