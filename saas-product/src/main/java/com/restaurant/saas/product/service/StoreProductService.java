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
import java.time.LocalTime;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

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
    private final VariantStock variants;
    private final SalesMenuService menus;
    private final SupplyService supply;

    public StoreProductService(ProdProductMapper productMapper, ProdProductStoreMapper storeMapper,
                               ProdSkuMapper skuMapper, ProdCategoryMapper categoryMapper,
                               OrgStoreLookupService orgLookup,
                               ProductCache productCache, ProductService productService, VariantStock variants, SalesMenuService menus, SupplyService supply) {
        this.supply = supply;
        this.menus=menus;
        this.variants = variants;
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
                    .in(ProdSku::getProductId, productIds)
                    .orderByAsc(ProdSku::getSort).orderByAsc(ProdSku::getId))) {
                skuMap.computeIfAbsent(sku.getProductId(), k -> new ArrayList<>()).add(sku);
            }
            Map<Long,ProductDtos.Variant> prices = variants.list(tenantId, storeId, null);
            for (ProdProductStore row : rows) {
                ProdProduct p = productMap.get(row.getProductId());
                if (p == null) continue;
                out.add(toStoreProductVO(p, row, skuMap.getOrDefault(p.getId(), Collections.emptyList()), prices));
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

    private ProductDtos.StoreProductVO toStoreProductVO(ProdProduct p, ProdProductStore row, List<ProdSku> activeSkus, Map<Long,ProductDtos.Variant> settings) {
        PriceResolver.Price price = PriceResolver.resolve(p, row, null, activeSkus);
        ProductDtos.StoreProductVO vo = new ProductDtos.StoreProductVO();
        vo.setProductId(p.getId());
        vo.setDefaultName(p.getName());
        vo.setLocalName(row.getLocalName());
        vo.setLocalHours(row.getLocalHours());
        vo.setLocalCategory(row.getLocalCategory());
        vo.setProductName(StringUtils.hasText(row.getLocalName()) ? row.getLocalName() : p.getName());
        vo.setSpec(p.getSpec());
        vo.setUnit(p.getUnit());
        vo.setImage(p.getImage());
        vo.setMenuRules(MenuPolicy.withHours(p.getMenuRules(), row.getLocalHours()));
        BigDecimal lowest = null;
        boolean custom = false;
        for (ProdSku sku : activeSkus) {
            ProductDtos.Variant v = settings.getOrDefault(sku.getId(), new ProductDtos.Variant());
            v.setName(sku.getName());
            v.setSkuId(sku.getId());
            v.setProductId(p.getId());
            v.setBasePrice(PriceResolver.resolve(p, row, sku.getId(), activeSkus).getPrice());
            BigDecimal amount = v.getPrice() == null ? v.getBasePrice() : v.getPrice();
            if (v.getPrice() != null) custom = true;
            lowest = lowest == null ? amount : lowest.min(amount);
            vo.getVariants().add(v);
        }
        vo.setCategoryId(p.getCategoryId());
        vo.setSource(p.getSource());
        vo.setJoinMemberDiscount(p.getJoinMemberDiscount() != null && p.getJoinMemberDiscount() == 1);
        vo.setSuggestPrice(p.getSuggestPrice());
        vo.setSalePrice(row.getSalePrice());
        vo.setPriceOverride(row.getPriceOverride() != null && row.getPriceOverride() == 1);
        vo.setEffectivePrice(custom ? lowest : price.getPrice());
        vo.setPriceSource(custom ? "STORE_SKU" : price.getSource());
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
        if (Integer.valueOf(0).equals(store.getBusinessStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "门店已打烊");
        }
        if (store.getStatus() != null && store.getStatus() == 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "门店已停用，暂不接待点餐");
        }
        List<ProductDtos.StoreProductVO> all = loadStoreProducts(tenantId, storeId);
        LocalTime now = LocalTime.now();
        Map<Long, ProductDtos.StoreProductVO> offered = new HashMap<>();
        for (ProductDtos.StoreProductVO item : all) {
            if (Integer.valueOf(1).equals(item.getProductStatus()) && Integer.valueOf(1).equals(item.getStoreStatus())
                    && MenuPolicy.open(item.getMenuRules(), now)) offered.put(item.getProductId(), item);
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
        Map<String,Long> localCategories = new HashMap<>();
        Map<Long,Integer> capacity = supply.capacity(tenantId,storeId);
        Map<Long,SalesMenuService.Menu> active=menus.current(tenantId,storeId,true);
        Map<Long,ProductApiDtos.MenuCategory> menus=new java.util.LinkedHashMap<>();
        ProductApiDtos.MenuCategory other = null;
        for (ProductDtos.StoreProductVO vo : all) {
            if (!offered.containsKey(vo.getProductId())) continue;
            ProductApiDtos.MenuProduct mp = new ProductApiDtos.MenuProduct();
            mp.setProductId(vo.getProductId());
            mp.setName(vo.getProductName());
            mp.setSpec(vo.getSpec());
            mp.setUnit(vo.getUnit());
            mp.setImage(vo.getImage());
            Long categoryId = vo.getCategoryId() == null ? 0L : vo.getCategoryId();
            if (StringUtils.hasText(vo.getLocalCategory())) {
                String title = vo.getLocalCategory();
                categoryId = localCategories.computeIfAbsent(title, ignored -> -vo.getProductId());
                if (!catMap.containsKey(categoryId)) {
                    ProductApiDtos.MenuCategory local = new ProductApiDtos.MenuCategory();
                    local.setId(categoryId);
                    local.setName(title);
                    local.setSort(catMap.size());
                    catMap.put(categoryId,local);
                }
            }
            mp.setCategoryId(categoryId);
            SalesMenuService.Menu menu=active.get(vo.getProductId());
            boolean custom=Boolean.TRUE.equals(vo.getPriceOverride());
            mp.setPrice(SalesMenuService.price(menu,vo.getEffectivePrice(),custom));
            mp.setMemberDiscount(Boolean.TRUE.equals(vo.getJoinMemberDiscount()));
            int stock = vo.getStock() == null ? 0 : Math.max(vo.getStock(), 0);
            int limit = capacity.getOrDefault(vo.getProductId(),Integer.MAX_VALUE);
            stock = Math.min(stock,limit);
            mp.setStock(stock);
            mp.setSoldOut(stock <= 0);
            for (ProductDtos.Variant v : vo.getVariants()) {
                ProductApiDtos.MenuSku ms = new ProductApiDtos.MenuSku();
                ms.setSkuId(v.getSkuId());
                ms.setName(v.getName());
                ms.setPrice(v.getPrice() == null ? SalesMenuService.price(menu,v.getBasePrice(),custom) : v.getPrice());
                if(mp.getSkus().isEmpty() || ms.getPrice().compareTo(mp.getPrice())<0) mp.setPrice(ms.getPrice());
                ms.setStock(v.getStock() == null ? stock : Math.min(limit,v.getStock()));
                ms.setIndependent(v.getStock() != null);
                ms.setSort(mp.getSkus().size() + 1);
                mp.getSkus().add(ms);
            }
            if (!mp.getSkus().isEmpty()) {
                mp.setSoldOut(mp.getSkus().stream().noneMatch(s -> s.getStock() > 0));
            }
            if (vo.getMenuRules() != null) {
                // 按当前门店计算可选项，不能修改缓存中的商品。
                mp.setMenuRules(MenuPolicy.forStore(vo.getMenuRules(), offered));
                if (mp.getMenuRules().getGroups().stream().anyMatch(g -> g.isRequired()
                        && g.getChoices().stream().allMatch(ProductApiDtos.Choice::isUnavailable))) mp.setSoldOut(true);
            }
            if(menu!=null) {
                ProductApiDtos.MenuCategory group=menus.computeIfAbsent(menu.id,key->{
                    ProductApiDtos.MenuCategory g=new ProductApiDtos.MenuCategory();
                    g.setId(-1000000000L-key);
                    g.setName(menu.name);
                    g.setSort(-menu.priority);
                    return g;
                });
                mp.setCategoryId(group.getId());
                group.getProducts().add(mp);
                continue;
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
        vo.getCategories().addAll(menus.values());
        vo.getCategories().sort(java.util.Comparator.comparing(ProductApiDtos.MenuCategory::getSort));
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
        ProdProductStore row = lockStoreRow(tenantId, storeId, productId);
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
        ProdProductStore row = lockStoreRow(tenantId, storeId, productId);
        row.setStatus(req.getStatus());
        row.setUpdatedAt(LocalDateTime.now());
        storeMapper.updateById(row);
        productCache.evictStore(tenantId, storeId);
        return findVO(tenantId, storeId, productId);
    }

    // ===================== 门店自建商品（source=STORE，自动铺货） =====================

    @Transactional
    public ProductDtos.StoreProductVO createSelf(UserContext ctx, Long storeId, ProductDtos.ProductReq req) {
        // 门店仅能在授权门店内新建，租户级商品仍由总部维护。
        if (!"ALL".equals(ctx.getDataScope()) && !"STORE".equals(ctx.getDataScope())
                && !"CUSTOM".equals(ctx.getDataScope())) {
            throw new BizException(ErrorCode.FORBIDDEN, "仅总部和授权门店可自建商品");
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
        ProductDtos.Variant local = skuId == null ? null : variants.list(ctx.getTenantId(), storeId, productId).get(skuId);
        return toStockVO(storeId, productId, skuId, local != null && local.getStock() != null ? local.getStock() : row.getStock());
    }

    @Transactional
    public ProductDtos.StockVO setStock(UserContext ctx, Long storeId, Long productId, Long skuId,
                                        ProductDtos.StockReq req) {
        orgLookup.checkStoreAccess(ctx, storeId);
        if (req == null || req.getStock() == null || req.getStock() < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "stock 不能为空且不能为负");
        }
        Long tenantId = ctx.getTenantId();
        ProdProductStore row = lockStoreRow(tenantId, storeId, productId);
        if (skuId != null && skuId > 0) {
            ProductDtos.Variant variant = new ProductDtos.Variant();
            variant.setSkuId(skuId);
            variant.setStock(req.getStock());
            validateVariant(tenantId, productId, variant);
            variants.save(tenantId, storeId, productId, variant, true);
            productCache.evictStore(tenantId, storeId);
            return toStockVO(storeId, productId, skuId, req.getStock());
        }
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
        Long tenant = req.getTenantId(), store = req.getStoreId();
        MenuPolicy.check(StringUtils.hasText(req.getBizNo()) && req.getBizNo().length() <= 64, "预扣需要订单号");
        if (!variants.begin(req)) return new InternalDtos.StockOpVO(true, new ArrayList<>());
        TreeMap<String,Integer> allocations = new TreeMap<>();
        for (InternalDtos.ItemReq item : req.getItems()) {
            InternalDtos.PriceBatchItemVO quote = productService.resolveBatchItem(tenant, store, item);
            if (!Boolean.TRUE.equals(quote.getSaleable())) return unavailable(item.getProductId());
            allocations.merge(item.getProductId() + ":" + quote.getStockSku(), item.getQty(), Math::addExact);
            quote.getComponents().forEach((id, n) -> allocations.merge(id + ":0", n * item.getQty(), Math::addExact));
        }
        for (Map.Entry<String,Integer> e : allocations.entrySet()) {
            if (!variants.adjust(tenant, store, e.getKey(), e.getValue(), false)) {
                return unavailable(Long.valueOf(e.getKey().split(":")[0]));
            }
        }
        Long shortage = supply.reserve(req, allocations);
        if (shortage != null) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return new InternalDtos.StockOpVO(false, Collections.singletonList(new ProductDtos.FailedItem(shortage, "配方原料不足")));
        }
        variants.finish(req, allocations);
        productCache.evictStore(tenant, store);
        return new InternalDtos.StockOpVO(true, new ArrayList<>());
    }

    @Transactional
    public InternalDtos.StockOpVO release(InternalDtos.StockOpReq req) {
        validateStockOp(req);
        if (!StringUtils.hasText(req.getBizNo()) || req.getBizNo().length() > 64) {
            throw new BizException(ErrorCode.BAD_REQUEST, "库存回补必须提供业务号");
        }
        Long tenant = req.getTenantId(), store = req.getStoreId();
        if (variants.restore(req)) {
            productCache.evictStore(tenant, store);
            return new InternalDtos.StockOpVO(true, new ArrayList<>());
        }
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

    private ProdProductStore lockStoreRow(Long tenantId, Long storeId, Long productId) {
        ProdProductStore row = storeMapper.selectOne(new LambdaQueryWrapper<ProdProductStore>()
                .eq(ProdProductStore::getTenantId, tenantId).eq(ProdProductStore::getStoreId, storeId)
                .eq(ProdProductStore::getProductId, productId).last("FOR UPDATE"));
        if (row == null) throw new BizException(ErrorCode.NOT_FOUND, "门店未铺货该商品");
        return row;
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

    private InternalDtos.StockOpVO unavailable(Long id) {
        TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        return new InternalDtos.StockOpVO(false, Collections.singletonList(new ProductDtos.FailedItem(id, "库存不足或未铺货")));
    }

    private void validateVariant(Long tenant, Long product, ProductDtos.Variant v) {
        MenuPolicy.check(v != null && v.getSkuId() != null, "请选择规格");
        ProdSku sku = skuMapper.selectById(v.getSkuId());
        MenuPolicy.check(sku != null && tenant.equals(sku.getTenantId()) && product.equals(sku.getProductId()), "规格不存在");
        MenuPolicy.check(v.getPrice() == null || MenuPolicy.amount(v.getPrice()), "规格价格无效");
        MenuPolicy.check(v.getStock() == null || v.getStock() >= 0, "库存不能为负");
    }

    @Transactional
    public void updateVariant(UserContext ctx, Long store, Long product, ProductDtos.Variant v) {
        orgLookup.checkStoreAccess(ctx, store);
        Long tenant = ctx.getTenantId();
        lockStoreRow(tenant, store, product);
        validateVariant(tenant, product, v);
        variants.save(tenant, store, product, v, false);
        productCache.evictStore(tenant, store);
    }

    @Transactional
    public void saveSettings(UserContext ctx, Long store, Long product, ProductDtos.StoreSettings settings) {
        orgLookup.checkStoreAccess(ctx, store);
        ProdProductStore row = lockStoreRow(ctx.getTenantId(), store, product);
        if (settings.getLocalName() != null) {
            String name = settings.getLocalName().trim();
            MenuPolicy.check(name.length() <= 64, "门店商品名最多 64 字");
            row.setLocalName(name);
        }
        if (settings.getLocalCategory() != null) {
            String title = settings.getLocalCategory().trim();
            MenuPolicy.check(title.length() <= 32, "分类最多 32 字");
            row.setLocalCategory(title);
        }
        if (settings.getLocalHours() != null) {
            String hours = settings.getLocalHours();
            String clock = "([01][0-9]|2[0-3]):[0-5][0-9]";
            MenuPolicy.check(hours.isEmpty() || "ALL".equals(hours) ||
                    (hours.matches(clock + "-" + clock) && !hours.substring(0,5).equals(hours.substring(6))), "售卖时段无效");
            row.setLocalHours(hours);
        }
        row.setUpdatedAt(LocalDateTime.now());
        storeMapper.updateById(row);
        productCache.evictStore(ctx.getTenantId(), store);
    }
}
