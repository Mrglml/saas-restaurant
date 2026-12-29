package com.restaurant.saas.product.service;

import org.springframework.dao.DuplicateKeyException;
import java.util.TreeMap;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.product.dto.InternalDtos;
import com.restaurant.saas.product.dto.ProductDtos;
import com.restaurant.saas.product.entity.ProdCategory;
import com.restaurant.saas.product.entity.ProdProduct;
import com.restaurant.saas.product.entity.ProdProductStore;
import com.restaurant.saas.product.entity.ProdSku;
import com.restaurant.saas.product.mapper.ProdCategoryMapper;
import com.restaurant.saas.product.mapper.ProdProductMapper;
import com.restaurant.saas.product.mapper.ProdProductStoreMapper;
import com.restaurant.saas.product.mapper.ProdSkuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 门店铺货视图：商品列表（生效价）、改价、上下架、自建商品、库存；以及内部库存预扣/回补/核销。 */
@Service
public class StoreProductService {

    private final ProdProductMapper productMapper;
    private final ProdProductStoreMapper storeMapper;
    private final ProdSkuMapper skuMapper;
    private final ProdCategoryMapper categoryMapper;
    private final OrgStoreLookupService orgLookup;
    private final ProductCache productCache;
    private final ProductService productService;

    public StoreProductService(ProdProductMapper productMapper, ProdProductStoreMapper storeMapper,
                               ProdSkuMapper skuMapper, ProdCategoryMapper categoryMapper,
                               OrgStoreLookupService orgLookup,
                               ProductCache productCache, ProductService productService) {
        this.productMapper = productMapper;
        this.storeMapper = storeMapper;
        this.skuMapper = skuMapper;
        this.categoryMapper = categoryMapper;
        this.orgLookup = orgLookup;
        this.productCache = productCache;
        this.productService = productService;
    }

    // ===================== 门店商品列表 =====================

    public List<ProductDtos.StoreProductVO> list(UserContext ctx, Long storeId, String keyword,
                                                 Long categoryId, Integer status) {
        orgLookup.checkStoreAccess(ctx, storeId);
        List<ProductDtos.StoreProductVO> all = loadStoreProducts(ctx.getTenantId(), storeId);
        List<ProductDtos.StoreProductVO> out = new ArrayList<>();
        for (ProductDtos.StoreProductVO vo : all) {
            if (StringUtils.hasText(keyword)
                    && (vo.getProductName() == null || !vo.getProductName().contains(keyword))) continue;
            if (categoryId != null && !categoryId.equals(vo.getCategoryId())) continue;
            if (status != null && !status.equals(vo.getStoreStatus())) continue;
            out.add(vo);
        }
        return out;
    }

    private List<ProductDtos.StoreProductVO> loadStoreProducts(Long tenantId, Long storeId) {
        List<ProductDtos.StoreProductVO> cached = productCache.get(tenantId, storeId);
        if (cached != null) return cached;

        List<ProdProductStore> rows = storeMapper.selectList(new LambdaQueryWrapper<ProdProductStore>()
                .eq(ProdProductStore::getTenantId, tenantId)
                .eq(ProdProductStore::getStoreId, storeId)
                .orderByDesc(ProdProductStore::getId));
        List<ProductDtos.StoreProductVO> out = new ArrayList<>();
        if (!rows.isEmpty()) {
            List<Long> productIds = new ArrayList<>();
            for (ProdProductStore r : rows) {
                if (!productIds.contains(r.getProductId())) productIds.add(r.getProductId());
            }
            Map<Long, ProdProduct> productMap = new HashMap<>();
            for (ProdProduct p : productMapper.selectList(new LambdaQueryWrapper<ProdProduct>()
                    .eq(ProdProduct::getTenantId, tenantId).in(ProdProduct::getId, productIds))) {
                productMap.put(p.getId(), p);
            }
            Map<Long, List<ProdSku>> skuMap = new HashMap<>();
            for (ProdSku sku : skuMapper.selectList(new LambdaQueryWrapper<ProdSku>()
                    .eq(ProdSku::getTenantId, tenantId).eq(ProdSku::getStatus, 1)
                    .in(ProdSku::getProductId, productIds))) {
                skuMap.computeIfAbsent(sku.getProductId(), k -> new ArrayList<>()).add(sku);
            }
            for (ProdProductStore row : rows) {
                ProdProduct p = productMap.get(row.getProductId());
                if (p == null) continue;
                out.add(toStoreProductVO(p, row, skuMap.getOrDefault(p.getId(), Collections.emptyList())));
            }
        }
        productCache.put(tenantId, storeId, out);
        return out;
    }

    private ProductDtos.StoreProductVO findVO(Long tenantId, Long storeId, Long productId) {
        for (ProductDtos.StoreProductVO vo : loadStoreProducts(tenantId, storeId)) {
            if (productId.equals(vo.getProductId())) return vo;
        }
        throw new BizException(ErrorCode.NOT_FOUND, "门店未铺货该商品");
    }

    private ProductDtos.StoreProductVO toStoreProductVO(ProdProduct p, ProdProductStore row, List<ProdSku> activeSkus) {
        PriceResolver.Price price = PriceResolver.resolve(p, row, null, activeSkus);
        ProductDtos.StoreProductVO vo = new ProductDtos.StoreProductVO();
        vo.setProductId(p.getId());
        vo.setProductName(p.getName());
        vo.setSpec(p.getSpec());
        vo.setUnit(p.getUnit());
        vo.setImage(p.getImage());
        vo.setCategoryId(p.getCategoryId());
        vo.setSource(p.getSource());
        vo.setJoinMemberDiscount(p.getJoinMemberDiscount() != null && p.getJoinMemberDiscount() == 1);
        vo.setSuggestPrice(p.getSuggestPrice());
        vo.setSalePrice(row.getSalePrice());
        vo.setPriceOverride(row.getPriceOverride() != null && row.getPriceOverride() == 1);
        vo.setEffectivePrice(price.getPrice());
        vo.setPriceSource(price.getSource());
        vo.setStoreStatus(row.getStatus());
        vo.setProductStatus(p.getStatus());
        vo.setStock(row.getStock());
        return vo;
    }

    // ===================== C 端扫码点餐菜单 =====================

    /**
     * C 端菜单：仅返回启用分类与门店在售（商品启用 + 门店上架）商品；
     * 价格取门店生效价（改价优先，否则起售 SKU / 建议价），库存 <=0 标记估清；SKU 按 sort/id 排序。
     */
    public ProductApiDtos.MenuVO menu(Long tenantId, Long storeId) {
        if (tenantId == null || storeId == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/storeId 必填");
        }
        OrgStoreDTO store = orgLookup.requireStore(tenantId, storeId);
        if (store.getStatus() != null && store.getStatus() == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "门店已停用，暂不接待点餐");
        }
        List<ProductDtos.StoreProductVO> all = loadStoreProducts(tenantId, storeId);
        Map<Long, List<ProdSku>> skuMap = new HashMap<>();
        List<Long> onSaleIds = new ArrayList<>();
        for (ProductDtos.StoreProductVO vo : all) {
            boolean onSale = vo.getProductStatus() != null && vo.getProductStatus() == 1
                    && vo.getStoreStatus() != null && vo.getStoreStatus() == 1;
            if (onSale) onSaleIds.add(vo.getProductId());
        }
        if (!onSaleIds.isEmpty()) {
            for (ProdSku sku : skuMapper.selectList(new LambdaQueryWrapper<ProdSku>()
                    .eq(ProdSku::getTenantId, tenantId).eq(ProdSku::getStatus, 1)
                    .in(ProdSku::getProductId, onSaleIds)
                    .orderByAsc(ProdSku::getSort).orderByAsc(ProdSku::getId))) {
                skuMap.computeIfAbsent(sku.getProductId(), k -> new ArrayList<>()).add(sku);
            }
        }
        Map<Long, ProductApiDtos.MenuCategory> catMap = new java.util.LinkedHashMap<>();
        for (ProdCategory c : categoryMapper.selectList(new LambdaQueryWrapper<ProdCategory>()
                .eq(ProdCategory::getTenantId, tenantId).eq(ProdCategory::getStatus, 1)
                .orderByAsc(ProdCategory::getSort).orderByAsc(ProdCategory::getId))) {
            ProductApiDtos.MenuCategory mc = new ProductApiDtos.MenuCategory();
            mc.setId(c.getId());
            mc.setName(c.getName());
            mc.setSort(c.getSort());
            catMap.put(c.getId(), mc);
        }
        ProductApiDtos.MenuCategory other = null;
        for (ProductDtos.StoreProductVO vo : all) {
            if (!onSaleIds.contains(vo.getProductId())) continue;
            ProductApiDtos.MenuProduct mp = new ProductApiDtos.MenuProduct();
            mp.setProductId(vo.getProductId());
            mp.setName(vo.getProductName());
            mp.setSpec(vo.getSpec());
            mp.setUnit(vo.getUnit());
            mp.setImage(vo.getImage());
            Long categoryId = vo.getCategoryId() == null ? 0L : vo.getCategoryId();
            mp.setCategoryId(categoryId);
            mp.setPrice(vo.getEffectivePrice());
            mp.setMemberDiscount(Boolean.TRUE.equals(vo.getJoinMemberDiscount()));
            int stock = vo.getStock() == null ? 0 : Math.max(vo.getStock(), 0);
            mp.setStock(stock);
            mp.setSoldOut(stock <= 0);
            boolean override = Boolean.TRUE.equals(vo.getPriceOverride());
            for (ProdSku sku : skuMap.getOrDefault(vo.getProductId(), Collections.emptyList())) {
                if (sku.getPrice() == null) continue;
                ProductApiDtos.MenuSku ms = new ProductApiDtos.MenuSku();
                ms.setSkuId(sku.getId());
                ms.setName(sku.getName() == null ? "" : sku.getName());
                ms.setPrice(override && vo.getSalePrice() != null ? vo.getSalePrice() : sku.getPrice());
                ms.setSort(sku.getSort());
                mp.getSkus().add(ms);
            }
            ProductApiDtos.MenuCategory target = catMap.get(categoryId);
            if (target == null) {
                // 分类被停用或商品未归类：归入「其他」，避免在售商品从菜单消失
                if (other == null) {
                    other = new ProductApiDtos.MenuCategory();
                    other.setId(0L);
                    other.setName("其他");
                    other.setSort(Integer.MAX_VALUE);
                }
                target = other;
            }
            target.getProducts().add(mp);
        }
        ProductApiDtos.MenuVO vo = new ProductApiDtos.MenuVO();
        vo.setStoreId(storeId);
        for (ProductApiDtos.MenuCategory mc : catMap.values()) {
            if (!mc.getProducts().isEmpty()) vo.getCategories().add(mc);
        }
        if (other != null && !other.getProducts().isEmpty()) vo.getCategories().add(other);
        return vo;
    }

    // ===================== 门店改价 / 上下架 =====================

    @Transactional
    public ProductDtos.StoreProductVO updatePrice(UserContext ctx, Long storeId, Long productId,
                                                  ProductDtos.PriceReq req) {
        orgLookup.checkStoreAccess(ctx, storeId);
        if (req == null || req.getSalePrice() == null || req.getSalePrice().compareTo(BigDecimal.ZERO) < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "salePrice 不能为空且不能为负");
        }
        if (req.getSalePrice().scale() > 2) {
            throw new BizException(ErrorCode.BAD_REQUEST, "salePrice 最多两位小数");
        }
        Long tenantId = ctx.getTenantId();
        ProdProductStore row = requireStoreRow(tenantId, storeId, productId);
        // override=false 时保留 salePrice 但不参与计算
        row.setSalePrice(req.getSalePrice().setScale(2, RoundingMode.HALF_UP));
        row.setPriceOverride(Boolean.TRUE.equals(req.getOverride()) ? 1 : 0);
        row.setUpdatedAt(LocalDateTime.now());
        storeMapper.updateById(row);
        productCache.evictStore(tenantId, storeId);
        return findVO(tenantId, storeId, productId);
    }

    @Transactional
    public ProductDtos.StoreProductVO updateStatus(UserContext ctx, Long storeId, Long productId,
                                                   ProductDtos.StatusReq req) {
        orgLookup.checkStoreAccess(ctx, storeId);
        if (req == null || req.getStatus() == null || (req.getStatus() != 0 && req.getStatus() != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 0/1");
        }
        Long tenantId = ctx.getTenantId();
        ProdProductStore row = requireStoreRow(tenantId, storeId, productId);
        row.setStatus(req.getStatus());
        row.setUpdatedAt(LocalDateTime.now());
        storeMapper.updateById(row);
        productCache.evictStore(tenantId, storeId);
        return findVO(tenantId, storeId, productId);
    }

    // ===================== 门店自建商品（source=STORE，自动铺货） =====================

    @Transactional
    public ProductDtos.StoreProductVO createSelf(UserContext ctx, Long storeId, ProductDtos.ProductReq req) {
        // 门店自建商品属于配置行为：仅配置主体（连锁总部/独立单店老板，范围均为 ALL）可用；
        // 连锁门店只能使用总部定义并下发的商品，品牌管理员也不参与连锁级配置
        if (!"ALL".equals(ctx.getDataScope())) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅配置主体（连锁总部/独立单店）可创建门店自建商品");
        }
        orgLookup.checkStoreAccess(ctx, storeId);
        Long tenantId = ctx.getTenantId();
        ProdProduct product = productService.insertProduct(tenantId, "STORE", storeId, req, ctx.getUserId());
        LocalDateTime now = LocalDateTime.now();
        ProdProductStore row = new ProdProductStore();
        row.setTenantId(tenantId);
        row.setStoreId(storeId);
        row.setProductId(product.getId());
        row.setSalePrice(product.getSuggestPrice());
        row.setPriceOverride(0);
        row.setStatus(1);
        row.setStock(0);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        storeMapper.insert(row);
        if (req.getSkus() != null) {
            for (ProductDtos.SkuReq skuReq : req.getSkus()) {
                productService.insertSku(tenantId, product.getId(), skuReq);
            }
        }
        productCache.evictStore(tenantId, storeId);
        return findVO(tenantId, storeId, product.getId());
    }

    // ===================== 库存查询/设置 =====================

    public ProductDtos.StockVO getStock(UserContext ctx, Long storeId, Long productId, Long skuId) {
        orgLookup.checkStoreAccess(ctx, storeId);
        ProdProductStore row = requireStoreRow(ctx.getTenantId(), storeId, productId);
        return toStockVO(storeId, productId, skuId, row.getStock());
    }

    @Transactional
    public ProductDtos.StockVO setStock(UserContext ctx, Long storeId, Long productId, Long skuId,
                                        ProductDtos.StockReq req) {
        orgLookup.checkStoreAccess(ctx, storeId);
        if (req == null || req.getStock() == null || req.getStock() < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "stock 不能为空且不能为负");
        }
        Long tenantId = ctx.getTenantId();
        ProdProductStore row = requireStoreRow(tenantId, storeId, productId);
        row.setStock(req.getStock());
        row.setUpdatedAt(LocalDateTime.now());
        storeMapper.updateById(row);
        productCache.evictStore(tenantId, storeId);
        // 库存以数据库为准；后续若引入 Redis 库存缓存，需同步写 {t:tid}:stock:{storeId}:{skuKey}
        return toStockVO(storeId, productId, skuId, row.getStock());
    }

    // ===================== 内部：库存预扣 / 回补 / 核销 =====================

    /** 全成功或全失败：任一商品库存不足则回滚本请求已扣减的库存。 */
    @Transactional
    public InternalDtos.StockOpVO reserve(InternalDtos.StockOpReq req) {
        validateStockOp(req);
        List<InternalDtos.ItemReq> reserved = new ArrayList<>();
        for (InternalDtos.ItemReq item : req.getItems()) {
            int rows = storeMapper.deductStock(req.getTenantId(), req.getStoreId(), item.getProductId(), item.getQty());
            if (rows == 0) {
                for (InternalDtos.ItemReq r : reserved) {
                    storeMapper.addStock(req.getTenantId(), req.getStoreId(), r.getProductId(), r.getQty());
                }
                if (!reserved.isEmpty()) productCache.evictStore(req.getTenantId(), req.getStoreId());
                List<ProductDtos.FailedItem> failed = new ArrayList<>();
                failed.add(new ProductDtos.FailedItem(item.getProductId(), "库存不足或未铺货"));
                return new InternalDtos.StockOpVO(false, failed);
            }
            reserved.add(item);
        }
        productCache.evictStore(req.getTenantId(), req.getStoreId());
        return new InternalDtos.StockOpVO(true, new ArrayList<>());
    }

    @Transactional
    public InternalDtos.StockOpVO release(InternalDtos.StockOpReq req) {
        validateStockOp(req);
        if (!StringUtils.hasText(req.getBizNo()) || req.getBizNo().length() > 64) {
            throw new BizException(ErrorCode.BAD_REQUEST, "库存回补必须提供业务号");
        }
        Long tenant = req.getTenantId(), store = req.getStoreId();
        String biz = req.getBizNo();
        TreeMap<Long, Integer> quantities = new TreeMap<>();
        for (InternalDtos.ItemReq item : req.getItems()) {
            quantities.merge(item.getProductId(), item.getQty(), Math::addExact);
        }
        List<ProductDtos.FailedItem> failed = new ArrayList<>();
        for (Long product : quantities.keySet()) {
            int qty = quantities.get(product);
            try {
                storeMapper.recordRelease(tenant, store, biz, product, qty);
            } catch (DuplicateKeyException duplicate) {
                if (!Integer.valueOf(qty).equals(storeMapper.releasedQty(tenant, store, biz, product))) {
                    throw new BizException(ErrorCode.IDEMPOTENT_CONFLICT, "同一业务号的库存回补数量不一致");
                }
                continue;
            }
            if (storeMapper.addStock(tenant, store, product, qty) == 0) {
                storeMapper.discardRelease(tenant, store, biz, product);
                failed.add(new ProductDtos.FailedItem(product, "门店未铺货"));
            }
        }
        productCache.evictStore(req.getTenantId(), req.getStoreId());
        return new InternalDtos.StockOpVO(failed.isEmpty(), failed);
    }

    /** 核销：reserve 时已扣减 DB 库存，settle 无需再动。 */
    public InternalDtos.StockOpVO settle(InternalDtos.StockOpReq req) {
        validateStockOp(req);
        return new InternalDtos.StockOpVO(true, new ArrayList<>());
    }

    // ===================== 内部工具 =====================

    private void validateStockOp(InternalDtos.StockOpReq req) {
        if (req == null || req.getTenantId() == null || req.getStoreId() == null
                || req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/storeId/items 不能为空");
        }
        for (InternalDtos.ItemReq item : req.getItems()) {
            if (item == null || item.getProductId() == null || item.getQty() == null
                    || item.getQty() <= 0 || item.getQty() > 999) {
                throw new BizException(ErrorCode.BAD_REQUEST, "items 中 productId/qty 非法");
            }
        }
    }

    private ProdProductStore requireStoreRow(Long tenantId, Long storeId, Long productId) {
        ProdProductStore row = productService.findStoreRow(tenantId, storeId, productId);
        if (row == null) throw new BizException(ErrorCode.NOT_FOUND, "门店未铺货该商品");
        return row;
    }

    private ProductDtos.StockVO toStockVO(Long storeId, Long productId, Long skuId, Integer stock) {
        ProductDtos.StockVO vo = new ProductDtos.StockVO();
        vo.setStoreId(storeId);
        vo.setProductId(productId);
        vo.setSkuId(skuId == null ? 0L : skuId);
        vo.setStock(stock);
        return vo;
    }
}
