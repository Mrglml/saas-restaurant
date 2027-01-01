package com.restaurant.saas.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.time.LocalTime;
import java.util.Set;

/** 连锁商品中心：分类校验、CRUD、SKU、下发铺货，以及 trade/marketing 用的批量价格查询。 */
@Service
public class ProductService {

    private final ProdProductMapper productMapper;
    private final ProdSkuMapper skuMapper;
    private final ProdProductStoreMapper storeMapper;
    private final ProdCategoryMapper categoryMapper;
    private final OrgStoreLookupService orgLookup;
    private final ProductCache productCache;
    private final VariantStock variants;
    private final SalesMenuService menus;
    private final IngredientBridge supply;

    public ProductService(ProdProductMapper productMapper, ProdSkuMapper skuMapper,
                          ProdProductStoreMapper storeMapper, ProdCategoryMapper categoryMapper,
                          OrgStoreLookupService orgLookup, ProductCache productCache, VariantStock variants, SalesMenuService menus, IngredientBridge supply) {
        this.supply = supply;
        this.menus = menus;
        this.variants = variants;
        this.productMapper = productMapper;
        this.skuMapper = skuMapper;
        this.storeMapper = storeMapper;
        this.categoryMapper = categoryMapper;
        this.orgLookup = orgLookup;
        this.productCache = productCache;
    }

    // ===================== 连锁商品 CRUD =====================

    public PageResult<ProdProduct> page(UserContext ctx, long pageNum, long pageSize, String keyword,
                                        Long categoryId, Integer status, String source) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        String src = StringUtils.hasText(source) ? source : "CHAIN";
        if (!"CHAIN".equals(src) && !"STORE".equals(src)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "source 仅支持 CHAIN/STORE");
        }
        LambdaQueryWrapper<ProdProduct> qw = new LambdaQueryWrapper<ProdProduct>()
                .eq(ProdProduct::getTenantId, ctx.getTenantId())
                .eq(ProdProduct::getSource, src)
                .orderByDesc(ProdProduct::getId);
        if (StringUtils.hasText(keyword)) qw.and(q -> q.like(ProdProduct::getName, keyword).or().like(ProdProduct::getItemCode, keyword));
        if (categoryId != null) qw.eq(ProdProduct::getCategoryId, categoryId);
        if (status != null) qw.eq(ProdProduct::getStatus, status);
        if ("STORE".equals(src)) {
            // 门店自建商品按操作者范围收敛：ALL 全租户；BRAND 仅本品牌门店；STORE/CUSTOM 仅授权门店
            String scope = ctx.getDataScope() == null ? "" : ctx.getDataScope();
            if ("ALL".equals(scope)) {
                // 不限
            } else if ("BRAND".equals(scope)) {
                List<Long> brandStoreIds = orgLookup.listStoreIdsByBrand(ctx, ctx.getBrandId());
                if (brandStoreIds.isEmpty()) return PageResult.of(0, new ArrayList<>());
                qw.in(ProdProduct::getStoreId, brandStoreIds);
            } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
                if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) {
                    return PageResult.of(0, new ArrayList<>());
                }
                qw.in(ProdProduct::getStoreId, ctx.getStoreIds());
            } else {
                return PageResult.of(0, new ArrayList<>());
            }
        }
        Page<ProdProduct> page = productMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        if (!"ALL".equals(ctx.getDataScope())) {
            page.getRecords().forEach(p -> p.setCostPrice(null));
        }
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    public ProductDtos.ProductDetailVO detail(UserContext ctx, Long id) {
        ProdProduct product = requireProduct(ctx.getTenantId(), id);
        // source=STORE 门店自建商品按门店数据范围收敛：ALL 不限；BRAND 仅本品牌门店；STORE/CUSTOM 仅授权门店，越权 40301；CHAIN 商品不受限
        checkStoreProductRead(ctx, product);
        ProductDtos.ProductDetailVO vo = new ProductDtos.ProductDetailVO();
        if (!"ALL".equals(ctx.getDataScope())) product.setCostPrice(null);
        vo.setProduct(product);
        vo.setSkus(listSkusInternal(ctx.getTenantId(), id, false));
        return vo;
    }

    @Transactional
    public ProductDtos.ProductDetailVO create(UserContext ctx, ProductDtos.ProductReq req) {
        requireChainManage(ctx);
        ProdProduct product = insertProduct(ctx.getTenantId(), "CHAIN", 0L, req, ctx.getUserId());
        if ("SINGLE".equals(ctx.getTenantMode())) {
            ProductDtos.DistributeReq single = new ProductDtos.DistributeReq();
            single.setStoreIds(java.util.Collections.singletonList(orgLookup.singleStore(ctx.getTenantId())));
            if (distribute(ctx, product.getId(), single).getCreated() != 1) {
                throw new BizException(ErrorCode.BAD_REQUEST, "商品加入单店失败");
            }
        }
        if (req.getSkus() != null) {
            for (ProductDtos.SkuReq skuReq : req.getSkus()) {
                insertSku(ctx.getTenantId(), product.getId(), skuReq);
            }
        }
        ProductDtos.ProductDetailVO vo = new ProductDtos.ProductDetailVO();
        vo.setProduct(product);
        vo.setSkus(listSkusInternal(ctx.getTenantId(), product.getId(), false));
        return vo;
    }

    @Transactional
    public ProductDtos.ProductDetailVO update(UserContext ctx, Long id, ProductDtos.ProductReq req) {
        requireChainManage(ctx);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        ProdProduct product = requireProduct(ctx.getTenantId(), id);
        if (!"CHAIN".equals(product.getSource())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "门店自建商品请到门店商品接口修改");
        }
        if (req.getName() != null) {
            if (req.getName().trim().isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "商品名称不能为空");
            product.setName(req.getName().trim());
        }
        if (req.getCategoryId() != null) {
            checkCategory(ctx.getTenantId(), req.getCategoryId());
            product.setCategoryId(req.getCategoryId());
        }
        if (req.getSpec() != null) product.setSpec(req.getSpec());
        if (req.getUnit() != null) product.setUnit(req.getUnit());
        applyRules(product, req);
        if (req.getImage() != null) product.setImage(req.getImage());
        if (req.getSuggestPrice() != null) {
            checkPrice(req.getSuggestPrice(), "suggestPrice");
            product.setSuggestPrice(scale(req.getSuggestPrice()));
        }
        if (req.getJoinMemberDiscount() != null) {
            checkFlag(req.getJoinMemberDiscount(), "joinMemberDiscount");
            product.setJoinMemberDiscount(req.getJoinMemberDiscount());
        }
        product.setUpdatedAt(LocalDateTime.now());
        productMapper.updateById(product);
        productCache.evictTenant(ctx.getTenantId());
        ProductDtos.ProductDetailVO vo = new ProductDtos.ProductDetailVO();
        vo.setProduct(product);
        vo.setSkus(listSkusInternal(ctx.getTenantId(), id, false));
        return vo;
    }

    public ProdProduct updateStatus(UserContext ctx, Long id, ProductDtos.StatusReq req) {
        requireChainManage(ctx);
        if (req == null || req.getStatus() == null || (req.getStatus() != 0 && req.getStatus() != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 0/1");
        }
        ProdProduct product = requireProduct(ctx.getTenantId(), id);
        if (!"CHAIN".equals(product.getSource())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "门店自建商品请到门店商品接口修改");
        }
        product.setStatus(req.getStatus());
        product.setUpdatedAt(LocalDateTime.now());
        productMapper.updateById(product);
        productCache.evictTenant(ctx.getTenantId());
        return product;
    }

    /** 连锁商品下发到门店：幂等（uk store_id+product_id），失败项单独返回。 */
    @Transactional
    public ProductDtos.DistributeVO distribute(UserContext ctx, Long productId, ProductDtos.DistributeReq req) {
        requireChainManage(ctx);
        Long tenantId = ctx.getTenantId();
        ProdProduct product = requireProduct(tenantId, productId);
        if (!"CHAIN".equals(product.getSource())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "仅连锁商品支持下发");
        }
        if (product.getStatus() == null || product.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "商品已停售，不能下发");
        }
        if (req == null || req.getStoreIds() == null || req.getStoreIds().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "storeIds 不能为空");
        }
        if (req.getStoreIds().size() > 500) {
            throw new BizException(ErrorCode.BAD_REQUEST, "单次最多下发 500 家门店");
        }
        ProductDtos.DistributeVO vo = new ProductDtos.DistributeVO();
        Set<Long> storeIds = new LinkedHashSet<>(req.getStoreIds());
        for (Long storeId : storeIds) {
            try {
                orgLookup.checkStoreAccess(ctx, storeId);
            } catch (BizException e) {
                vo.getFailed().add(new ProductDtos.FailedItem(storeId, e.getMessage()));
                continue;
            }
            Integer count = storeMapper.selectCount(new LambdaQueryWrapper<ProdProductStore>()
                    .eq(ProdProductStore::getTenantId, tenantId)
                    .eq(ProdProductStore::getStoreId, storeId)
                    .eq(ProdProductStore::getProductId, productId));
            if (count != null && count > 0) {
                vo.setSkipped(vo.getSkipped() + 1);
                continue;
            }
            LocalDateTime now = LocalDateTime.now();
            ProdProductStore row = new ProdProductStore();
            row.setTenantId(tenantId);
            row.setStoreId(storeId);
            row.setProductId(productId);
            row.setSalePrice(scale(product.getSuggestPrice()));
            row.setPriceOverride(0);
            row.setStatus(1);
            row.setStock(0);
            row.setCreatedAt(now);
            row.setUpdatedAt(now);
            try {
                storeMapper.insert(row);
                vo.setCreated(vo.getCreated() + 1);
                productCache.evictStore(tenantId, storeId);
            } catch (DuplicateKeyException e) {
                vo.setSkipped(vo.getSkipped() + 1);
            }
        }
        return vo;
    }

    // ===================== SKU =====================

    public List<ProdSku> listSkus(UserContext ctx, Long productId) {
        ProdProduct product = requireProduct(ctx.getTenantId(), productId);
        checkStoreProductRead(ctx, product);
        return listSkusInternal(ctx.getTenantId(), productId, false);
    }

    /** 门店自建商品（source=STORE）读取范围：ALL 不限；BRAND 仅本品牌门店；STORE/CUSTOM 仅授权门店。 */
    private void checkStoreProductRead(UserContext ctx, ProdProduct product) {
        if (!"STORE".equals(product.getSource()) || "ALL".equals(ctx.getDataScope())) return;
        orgLookup.checkStoreAccess(ctx, product.getStoreId());
    }

    @Transactional
    public ProdSku addSku(UserContext ctx, Long productId, ProductDtos.SkuReq req) {
        requireChainManage(ctx);
        requireProduct(ctx.getTenantId(), productId);
        ProdSku sku = insertSku(ctx.getTenantId(), productId, req);
        productCache.evictTenant(ctx.getTenantId());
        return sku;
    }

    @Transactional
    public ProdSku updateSku(UserContext ctx, Long productId, Long skuId, ProductDtos.SkuReq req) {
        requireChainManage(ctx);
        Long tenantId = ctx.getTenantId();
        requireProduct(tenantId, productId);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        ProdSku sku = skuMapper.selectById(skuId);
        if (sku == null || !tenantId.equals(sku.getTenantId()) || !productId.equals(sku.getProductId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "SKU 不存在");
        }
        if (req.getName() != null) {
            String name = req.getName().trim();
            if (name.isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "SKU 名称不能为空");
            Integer count = skuMapper.selectCount(new LambdaQueryWrapper<ProdSku>()
                    .eq(ProdSku::getProductId, productId).eq(ProdSku::getName, name).ne(ProdSku::getId, skuId));
            if (count != null && count > 0) throw new BizException(ErrorCode.BAD_REQUEST, "同商品下 SKU 名称重复");
            sku.setName(name);
        }
        if (req.getPrice() != null) {
            checkPrice(req.getPrice(), "price");
            sku.setPrice(scale(req.getPrice()));
        }
        if (req.getStatus() != null) {
            checkFlag(req.getStatus(), "status");
            sku.setStatus(req.getStatus());
        }
        if (req.getSort() != null) sku.setSort(req.getSort());
        sku.setUpdatedAt(LocalDateTime.now());
        skuMapper.updateById(sku);
        productCache.evictTenant(tenantId);
        return sku;
    }

    // ===================== 内部：批量价格/可售校验 =====================

    public List<InternalDtos.PriceBatchItemVO> priceBatch(InternalDtos.PriceBatchReq req) {
        if (req == null || req.getTenantId() == null || req.getStoreId() == null
                || req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/storeId/items 不能为空");
        }
        List<InternalDtos.PriceBatchItemVO> out = new ArrayList<>();
        Map<Long,String> costs=supply.costs(req.getTenantId(),req.getStoreId());
        Map<Long,SalesMenuService.Menu> active=menus.current(req.getTenantId(),req.getStoreId(),req.isDineIn());
        for (InternalDtos.ItemReq item : req.getItems()) {
            out.add(resolveBatchItem(req.getTenantId(), req.getStoreId(), item, item==null?null:active.get(item.getProductId()),costs));
        }
        return out;
    }

    InternalDtos.PriceBatchItemVO resolveBatchItem(Long tenantId, Long storeId, InternalDtos.ItemReq item) {
        return resolveBatchItem(tenantId,storeId,item,null,java.util.Collections.emptyMap());
    }

    private InternalDtos.PriceBatchItemVO resolveBatchItem(Long tenantId, Long storeId, InternalDtos.ItemReq item, SalesMenuService.Menu menu, Map<Long,String> costs) {
        if (item == null || item.getProductId() == null || item.getQty() == null
                || item.getQty() <= 0 || item.getQty() > 999) {
            throw new BizException(ErrorCode.BAD_REQUEST, "items 中 productId/qty 非法");
        }
        InternalDtos.PriceBatchItemVO vo = new InternalDtos.PriceBatchItemVO();
        vo.setProductId(item.getProductId());
        vo.setSkuId(item.getSkuId() == null ? 0L : item.getSkuId());
        vo.setQty(item.getQty());
        vo.setSaleable(false);

        ProdProduct product = productMapper.selectById(item.getProductId());
        if (product == null || !tenantId.equals(product.getTenantId())) {
            vo.setReason("商品不存在");
            return vo;
        }
        vo.setJoinMemberDiscount(product.getJoinMemberDiscount() != null && product.getJoinMemberDiscount() == 1);
        vo.setProductName(product.getName());
        vo.setCostPrice(IngredientBridge.cost(costs,product.getId(),product.getCostPrice()));
        vo.setSpec(product.getSpec());
        vo.setUnit(product.getUnit());
        vo.setCategoryId(product.getCategoryId());
        if (product.getStatus() == null || product.getStatus() != 1) {
            vo.setReason("商品已停售");
            return vo;
        }
        ProdProductStore store = findStoreRow(tenantId, storeId, product.getId());
        if (store == null) {
            vo.setReason("门店未铺货");
            return vo;
        }
        if (store.getStatus() == null || store.getStatus() != 1) {
            vo.setReason("门店已下架");
            return vo;
        }
        List<ProdSku> skus = listSkusInternal(tenantId, product.getId(), true);
        if (item.getSkuId() != null && item.getSkuId() > 0) {
            boolean found = false;
            for (ProdSku sku : skus) if (item.getSkuId().equals(sku.getId())) {
                found = true;
                vo.setSpec(sku.getName());
            }
            if (!found) {
                vo.setReason("规格不存在或已停售");
                return vo;
            }
        }
        if (StringUtils.hasText(store.getLocalName())) vo.setProductName(store.getLocalName());
        if (!MenuPolicy.open(MenuPolicy.withHours(product.getMenuRules(),store.getLocalHours()), LocalTime.now())) {
            vo.setReason("不在售卖时段");
            return vo;
        }
        Map<Long,ProductDtos.Variant> settings = variants.list(tenantId, storeId, product.getId());
        if (!settings.isEmpty() && vo.getSkuId() <= 0 && !skus.isEmpty()) {
            vo.setReason("请指定门店规格");
            return vo;
        }
        ProductDtos.Variant variant = settings.get(vo.getSkuId());
        int stock = store.getStock() == null ? 0 : store.getStock();
        if (variant != null && variant.getStock() != null) {
            stock = variant.getStock();
            vo.setStockSku(vo.getSkuId());
        }
        if (stock < item.getQty()) {
            vo.setReason("库存不足");
            return vo;
        }
        MenuPolicy.Selection selected;
        try {
            selected = MenuPolicy.select(product.getMenuRules(), item.getChoices());
        } catch (BizException invalid) {
            vo.setReason(invalid.getMessage());
            return vo;
        }
        for (Map.Entry<Long,Integer> child : selected.children.entrySet()) {
            ProdProduct part = productMapper.selectById(child.getKey());
            ProdProductStore row = findStoreRow(tenantId, storeId, child.getKey());
            if (!plainChild(tenantId, part) || !Integer.valueOf(1).equals(part.getStatus()) ||
                    !MenuPolicy.open(part.getMenuRules(), LocalTime.now()) || row == null ||
                    !Integer.valueOf(1).equals(row.getStatus()) || row.getStock() < item.getQty() * child.getValue() ||
                    !variants.list(tenantId, storeId, child.getKey()).isEmpty()) {
                vo.setReason("套餐或加料库存不足、已停售或需要单独选择规格");
                return vo;
            }
        }
        vo.setComponents(selected.children);
        if (!selected.children.isEmpty()) {
            BigDecimal cost = vo.getCostPrice();
            for (Map.Entry<Long,Integer> child : selected.children.entrySet()) {
                BigDecimal extra = IngredientBridge.cost(costs,child.getKey(),BigDecimal.ZERO);
                if (extra == null) { cost = null; break; }
                if (extra.signum()>0) cost=(cost==null?BigDecimal.ZERO:cost).add(extra.multiply(BigDecimal.valueOf(child.getValue())));
            }
            vo.setCostPrice(cost);
        }
        if (!selected.labels.isEmpty()) {
            String spec = (StringUtils.hasText(vo.getSpec()) ? vo.getSpec() + " / " : "") + String.join(" / ", selected.labels);
            if (spec.length() > 255) {
                vo.setReason("选择的选项描述过长");
                return vo;
            }
            vo.setSpec(spec);
        }
        PriceResolver.Price price = PriceResolver.resolve(product, store, item.getSkuId(), skus);
        boolean local = variant != null && variant.getPrice() != null;
        vo.setSaleable(true);
        boolean override=local || Integer.valueOf(1).equals(store.getPriceOverride());
        BigDecimal base=SalesMenuService.price(menu,local ? variant.getPrice() : price.getPrice(),override);
        vo.setEffectivePrice(base.add(selected.extra));
        vo.setPriceSource(local ? "STORE_SKU" : menu!=null && !override && menu.percent!=100 ? "MENU" : price.getSource());
        return vo;
    }

    // ===================== 内部工具 =====================

    ProdProduct requireProduct(Long tenantId, Long id) {
        ProdProduct p = productMapper.selectById(id);
        if (p == null || !tenantId.equals(p.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        return p;
    }

    ProdProductStore findStoreRow(Long tenantId, Long storeId, Long productId) {
        List<ProdProductStore> rows = storeMapper.selectList(new LambdaQueryWrapper<ProdProductStore>()
                .eq(ProdProductStore::getTenantId, tenantId)
                .eq(ProdProductStore::getStoreId, storeId)
                .eq(ProdProductStore::getProductId, productId));
        return rows.isEmpty() ? null : rows.get(0);
    }

    List<ProdSku> listSkusInternal(Long tenantId, Long productId, boolean activeOnly) {
        LambdaQueryWrapper<ProdSku> qw = new LambdaQueryWrapper<ProdSku>()
                .eq(ProdSku::getTenantId, tenantId)
                .eq(ProdSku::getProductId, productId)
                .orderByAsc(ProdSku::getSort).orderByAsc(ProdSku::getId);
        if (activeOnly) qw.eq(ProdSku::getStatus, 1);
        return skuMapper.selectList(qw);
    }

    /** 门店自建商品时复用的商品字段校验与插入（source=STORE）。 */
    ProdProduct insertProduct(Long tenantId, String source, Long storeId, ProductDtos.ProductReq req, Long operatorId) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "商品名称不能为空");
        }
        if (req.getSuggestPrice() == null) throw new BizException(ErrorCode.BAD_REQUEST, "suggestPrice 不能为空");
        checkPrice(req.getSuggestPrice(), "suggestPrice");
        Long categoryId = req.getCategoryId() == null ? 0L : req.getCategoryId();
        checkCategory(tenantId, categoryId);
        Integer join = req.getJoinMemberDiscount() == null ? 1 : req.getJoinMemberDiscount();
        checkFlag(join, "joinMemberDiscount");
        LocalDateTime now = LocalDateTime.now();
        ProdProduct p = new ProdProduct();
        p.setTenantId(tenantId);
        p.setSource(source);
        p.setStoreId(storeId == null ? 0L : storeId);
        p.setCategoryId(categoryId);
        p.setName(req.getName().trim());
        p.setSpec(req.getSpec() == null ? "" : req.getSpec());
        p.setUnit(StringUtils.hasText(req.getUnit()) ? req.getUnit() : "份");
        applyRules(p, req);
        MenuPolicy.check(req.getSkus() == null || req.getSkus().size() <= 60, "一次最多创建60个规格");
        p.setImage(req.getImage() == null ? "" : req.getImage());
        p.setSuggestPrice(scale(req.getSuggestPrice()));
        p.setJoinMemberDiscount(join);
        p.setStatus(1);
        p.setCreatedBy(operatorId == null ? 0L : operatorId);
        p.setCreatedAt(now);
        p.setUpdatedAt(now);
        productMapper.insert(p);
        return p;
    }

    ProdSku insertSku(Long tenantId, Long productId, ProductDtos.SkuReq req) {
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "SKU 名称不能为空");
        }
        if (req.getPrice() == null) throw new BizException(ErrorCode.BAD_REQUEST, "SKU 价格不能为空");
        checkPrice(req.getPrice(), "price");
        String name = req.getName().trim();
        Integer count = skuMapper.selectCount(new LambdaQueryWrapper<ProdSku>()
                .eq(ProdSku::getProductId, productId).eq(ProdSku::getName, name));
        if (count != null && count > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "同商品下 SKU 名称重复: " + name);
        }
        Integer status = req.getStatus() == null ? 1 : req.getStatus();
        checkFlag(status, "status");
        LocalDateTime now = LocalDateTime.now();
        ProdSku sku = new ProdSku();
        sku.setTenantId(tenantId);
        sku.setProductId(productId);
        sku.setName(name);
        sku.setPrice(scale(req.getPrice()));
        sku.setStatus(status);
        sku.setSort(req.getSort() == null ? 0 : req.getSort());
        sku.setCreatedAt(now);
        sku.setUpdatedAt(now);
        skuMapper.insert(sku);
        return sku;
    }

    private void requireChainManage(UserContext ctx) {
        ChainConfigGuard.requireChainManage(ctx, "连锁商品");
    }

    private void checkCategory(Long tenantId, Long categoryId) {
        if (categoryId == null || categoryId == 0) return;
        ProdCategory c = categoryMapper.selectById(categoryId);
        if (c == null || !tenantId.equals(c.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "分类不存在: " + categoryId);
        }
    }

    private void checkPrice(BigDecimal price, String field) {
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, field + " 不能为负");
        }
        if (price.scale() > 2) {
            throw new BizException(ErrorCode.BAD_REQUEST, field + " 最多两位小数");
        }
    }

    private void checkFlag(Integer v, String field) {
        if (v == null || (v != 0 && v != 1)) {
            throw new BizException(ErrorCode.BAD_REQUEST, field + " 仅支持 0/1");
        }
    }

    private BigDecimal scale(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private boolean plainChild(Long tenant, ProdProduct child) {
        return child != null && tenant.equals(child.getTenantId()) && "CHAIN".equals(child.getSource())
                && (child.getMenuRules() == null || child.getMenuRules().getGroups().isEmpty());
    }

    private void applyRules(ProdProduct p, ProductDtos.ProductReq req) {
        MenuPolicy.apply(p, req, id -> plainChild(p.getTenantId(), productMapper.selectById(id)));
    }
}
