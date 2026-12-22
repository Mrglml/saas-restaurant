package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.enums.ActivityTypeEnum;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktActivitySku;
import com.restaurant.saas.marketing.mapper.MktActivityItemMapper;
import com.restaurant.saas.marketing.mapper.MktActivityMapper;
import com.restaurant.saas.marketing.mapper.MktActivitySkuMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 营销活动统一配置服务（mkt_activity + 子表 items/skus）。 */
@Service
public class ActivityService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> ITEM_TYPES = new HashSet<>(Arrays.asList(
            "ALL", "CATEGORY", "PRODUCT", "GIFT", "COUPON", "POINTS_ITEM"));
    private static final Set<String> SCOPES = new HashSet<>(Arrays.asList("TENANT", "BRAND", "STORE"));

    private final MktActivityMapper activityMapper;
    private final MktActivityItemMapper itemMapper;
    private final MktActivitySkuMapper skuMapper;
    private final ActivitySchemaValidator validator;
    private final OrgLookupService orgLookup;
    private final MarketingCache cache;

    public ActivityService(MktActivityMapper activityMapper, MktActivityItemMapper itemMapper,
                           MktActivitySkuMapper skuMapper, ActivitySchemaValidator validator,
                           OrgLookupService orgLookup, MarketingCache cache) {
        this.activityMapper = activityMapper;
        this.itemMapper = itemMapper;
        this.skuMapper = skuMapper;
        this.validator = validator;
        this.orgLookup = orgLookup;
        this.cache = cache;
    }

    // ===================== 后台 CRUD =====================

    @Transactional
    public ActivityDtos.ActivityVO create(UserContext ctx, ActivityDtos.ActivityReq req, String forcedType) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        String typeCode = StringUtils.hasText(forcedType) ? forcedType : req.getActivityType();
        if (!StringUtils.hasText(typeCode)) throw new BizException(ErrorCode.BAD_REQUEST, "activityType 必填");
        if (!StringUtils.hasText(req.getName())) throw new BizException(ErrorCode.BAD_REQUEST, "name 必填");
        if (req.getStartTime() == null || req.getEndTime() == null || !req.getEndTime().isAfter(req.getStartTime())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "startTime 必须早于 endTime");
        }
        Long tenantId = ctx.getTenantId();
        String scopeType = normalizeScope(ctx, req.getScopeType(), req.getScopeId() == null ? 0L : req.getScopeId());
        Long scopeId = resolveScopeId(ctx, scopeType, req.getScopeId());
        String ruleJson = validator.validate(typeCode, req.getRuleJson());

        LocalDateTime now = LocalDateTime.now();
        MktActivity a = new MktActivity();
        a.setTenantId(tenantId);
        a.setName(req.getName().trim());
        a.setActivityType(typeCode);
        a.setScopeType(scopeType);
        a.setScopeId(scopeId);
        a.setRuleJson(ruleJson);
        a.setStartTime(req.getStartTime());
        a.setEndTime(req.getEndTime());
        a.setPriority(req.getPriority() == null ? 0 : req.getPriority());
        a.setQuotaTotal(req.getQuotaTotal() == null ? 0 : req.getQuotaTotal());
        a.setQuotaUsed(0);
        a.setStatus("DRAFT");
        a.setDescription(req.getDescription() == null ? "" : req.getDescription().trim());
        a.setCreatedBy(ctx.getUserId());
        a.setCreatedAt(now);
        a.setUpdatedAt(now);
        activityMapper.insert(a);

        if (req.getItems() != null) {
            replaceItems(a, req.getItems());
        }
        if (req.getSkus() != null) {
            replaceSkus(a, req.getSkus());
        }
        validateByTypeWithChildren(a, true);
        validateDirectedCampaignRef(ctx, a, false);
        cache.evictTenant(tenantId);
        return toVO(a, true);
    }

    @Transactional
    public ActivityDtos.ActivityVO update(UserContext ctx, Long id, ActivityDtos.ActivityReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        MktActivity a = requireAccessible(ctx, id);
        if ("ENABLED".equals(a.getStatus())) {
            // 启用中仅允许改名称/描述/结束时间
            if (req.getRuleJson() != null || req.getScopeType() != null || req.getStartTime() != null
                    || req.getItems() != null || req.getSkus() != null || req.getQuotaTotal() != null) {
                throw new BizException(ErrorCode.BAD_REQUEST, "活动启用中仅可修改名称/描述/结束时间，规则变更请先停用");
            }
            if (StringUtils.hasText(req.getName())) a.setName(req.getName().trim());
            if (req.getDescription() != null) a.setDescription(req.getDescription().trim());
            if (req.getEndTime() != null) {
                if (!req.getEndTime().isAfter(a.getStartTime())) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "endTime 必须晚于 startTime");
                }
                a.setEndTime(req.getEndTime());
            }
            a.setUpdatedAt(LocalDateTime.now());
            activityMapper.updateById(a);
            cache.evictTenant(a.getTenantId());
            return toVO(a, true);
        }
        if (StringUtils.hasText(req.getName())) a.setName(req.getName().trim());
        if (req.getDescription() != null) a.setDescription(req.getDescription().trim());
        if (req.getPriority() != null) a.setPriority(req.getPriority());
        if (req.getQuotaTotal() != null) {
            if (req.getQuotaTotal() < a.getQuotaUsed()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "quotaTotal 不能小于已用配额 " + a.getQuotaUsed());
            }
            a.setQuotaTotal(req.getQuotaTotal());
        }
        if (req.getStartTime() != null) a.setStartTime(req.getStartTime());
        if (req.getEndTime() != null) a.setEndTime(req.getEndTime());
        if (!a.getEndTime().isAfter(a.getStartTime())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "startTime 必须早于 endTime");
        }
        if (req.getScopeType() != null || req.getScopeId() != null) {
            String scopeType = normalizeScope(ctx, req.getScopeType() == null ? a.getScopeType() : req.getScopeType(),
                    req.getScopeId() == null ? a.getScopeId() : req.getScopeId());
            Long scopeId = resolveScopeId(ctx, scopeType, req.getScopeId() == null ? a.getScopeId() : req.getScopeId());
            a.setScopeType(scopeType);
            a.setScopeId(scopeId);
        }
        if (req.getRuleJson() != null) {
            a.setRuleJson(validator.validate(a.getActivityType(), req.getRuleJson()));
        }
        if (req.getItems() != null) replaceItems(a, req.getItems());
        if (req.getSkus() != null) replaceSkus(a, req.getSkus());
        a.setUpdatedAt(LocalDateTime.now());
        activityMapper.updateById(a);
        validateByTypeWithChildren(a, false);
        validateDirectedCampaignRef(ctx, a, "ENABLED".equals(a.getStatus()));
        cache.evictTenant(a.getTenantId());
        return toVO(a, true);
    }

    @Transactional
    public ActivityDtos.ActivityVO updateStatus(UserContext ctx, Long id, String status) {
        if (!"ENABLED".equals(status) && !"DISABLED".equals(status)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "status 仅支持 ENABLED/DISABLED");
        }
        MktActivity a = requireAccessible(ctx, id);
        if ("ENABLED".equals(status)) {
            validateByTypeWithChildren(a, true);
            validateDirectedCampaignRef(ctx, a, true);
            if (a.getEndTime().isBefore(LocalDateTime.now())) {
                throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "活动结束时间已过，无法启用");
            }
        }
        a.setStatus(status);
        a.setUpdatedAt(LocalDateTime.now());
        activityMapper.updateById(a);
        cache.evictTenant(a.getTenantId());
        return toVO(a, true);
    }

    public ActivityDtos.ActivityVO get(UserContext ctx, Long id) {
        return toVO(requireAccessible(ctx, id), true);
    }

    public PageResult<ActivityDtos.ActivityVO> page(UserContext ctx, long pageNum, long pageSize,
                                                    String activityType, String status, String keyword, String scopeType) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<MktActivity> qw = new LambdaQueryWrapper<MktActivity>()
                .eq(MktActivity::getTenantId, ctx.getTenantId())
                .orderByDesc(MktActivity::getId);
        if (StringUtils.hasText(activityType)) qw.eq(MktActivity::getActivityType, activityType);
        if (StringUtils.hasText(status)) qw.eq(MktActivity::getStatus, status);
        if (StringUtils.hasText(scopeType)) qw.eq(MktActivity::getScopeType, scopeType);
        if (StringUtils.hasText(keyword)) qw.like(MktActivity::getName, keyword);
        if (!applyListDataScope(ctx, qw)) {
            return PageResult.of(0, new ArrayList<>());
        }
        Page<MktActivity> page = activityMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        List<ActivityDtos.ActivityVO> list = new ArrayList<>();
        for (MktActivity a : page.getRecords()) list.add(toVO(a, false));
        return PageResult.of(page.getTotal(), list);
    }

    public PageResult<ActivityDtos.ActivityVO> pageByTypes(UserContext ctx, long pageNum, long pageSize,
                                                          java.util.Collection<String> types, String status, String keyword) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<MktActivity> qw = new LambdaQueryWrapper<MktActivity>()
                .eq(MktActivity::getTenantId, ctx.getTenantId())
                .in(MktActivity::getActivityType, types)
                .orderByDesc(MktActivity::getId);
        if (StringUtils.hasText(status)) qw.eq(MktActivity::getStatus, status);
        if (StringUtils.hasText(keyword)) qw.like(MktActivity::getName, keyword);
        if (!applyListDataScope(ctx, qw)) {
            return PageResult.of(0, new ArrayList<>());
        }
        Page<MktActivity> page = activityMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        List<ActivityDtos.ActivityVO> list = new ArrayList<>();
        for (MktActivity a : page.getRecords()) list.add(toVO(a, false));
        return PageResult.of(page.getTotal(), list);
    }

    /**
     * 列表数据范围收敛（与详情/写校验 checkScopeWritable 保持一致，避免「列表可见、详情 40301」）：
     * ALL 不限；STORE/CUSTOM 仅 scope_type=STORE 且 scope_id ∈ 本店；BRAND 仅本品牌 + 本品牌门店；其他返回空。
     */
    private boolean applyListDataScope(UserContext ctx, LambdaQueryWrapper<MktActivity> qw) {
        String ds = ctx.getDataScope() == null ? "" : ctx.getDataScope();
        if ("ALL".equals(ds)) return true;
        if ("BRAND".equals(ds)) {
            Long brandId = ctx.getBrandId();
            if (brandId == null) return false;
            List<Long> brandStoreIds = orgLookup.storeIdsOfBrand(ctx.getTenantId(), brandId);
            qw.and(w -> {
                w.nested(x -> x.eq(MktActivity::getScopeType, "BRAND").eq(MktActivity::getScopeId, brandId));
                if (!brandStoreIds.isEmpty()) {
                    w.or(x -> x.eq(MktActivity::getScopeType, "STORE").in(MktActivity::getScopeId, brandStoreIds));
                }
            });
            return true;
        }
        if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            List<Long> storeIds = ctx.getStoreIds();
            if (storeIds == null || storeIds.isEmpty()) return false;
            qw.eq(MktActivity::getScopeType, "STORE").in(MktActivity::getScopeId, storeIds);
            return true;
        }
        return false;
    }

    @Transactional
    public ActivityDtos.ActivityVO saveItems(UserContext ctx, Long id, List<ActivityDtos.ItemReq> items) {
        MktActivity a = requireAccessible(ctx, id);
        if ("ENABLED".equals(a.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "活动启用中不可修改明细，请先停用");
        }
        replaceItems(a, items == null ? new ArrayList<>() : items);
        a.setUpdatedAt(LocalDateTime.now());
        activityMapper.updateById(a);
        validateByTypeWithChildren(a, false);
        cache.evictTenant(a.getTenantId());
        return toVO(a, true);
    }

    @Transactional
    public ActivityDtos.ActivityVO saveSkus(UserContext ctx, Long id, List<ActivityDtos.SkuReq> skus) {
        MktActivity a = requireAccessible(ctx, id);
        if ("ENABLED".equals(a.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "活动启用中不可修改 SKU，请先停用");
        }
        replaceSkus(a, skus == null ? new ArrayList<>() : skus);
        a.setUpdatedAt(LocalDateTime.now());
        activityMapper.updateById(a);
        validateByTypeWithChildren(a, false);
        cache.evictTenant(a.getTenantId());
        return toVO(a, true);
    }

    // ===================== 查询/缓存（供计算、发奖、交易型活动使用） =====================

    public MktActivity requireActivity(Long tenantId, Long id) {
        MktActivity a = activityMapper.selectById(id);
        if (a == null || tenantId == null || !tenantId.equals(a.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "活动不存在: " + id);
        }
        return a;
    }

    public List<MktActivity> listByType(Long tenantId, String activityType) {
        return activityMapper.selectList(new LambdaQueryWrapper<MktActivity>()
                .eq(MktActivity::getTenantId, tenantId)
                .eq(MktActivity::getActivityType, activityType)
                .orderByAsc(MktActivity::getId));
    }

    public List<MktActivityItem> itemsOf(Long tenantId, Long activityId) {
        return itemMapper.selectList(new LambdaQueryWrapper<MktActivityItem>()
                .eq(MktActivityItem::getTenantId, tenantId)
                .eq(MktActivityItem::getActivityId, activityId)
                .orderByAsc(MktActivityItem::getSort).orderByAsc(MktActivityItem::getId));
    }

    public List<MktActivitySku> skusOf(Long tenantId, Long activityId) {
        return skuMapper.selectList(new LambdaQueryWrapper<MktActivitySku>()
                .eq(MktActivitySku::getTenantId, tenantId)
                .eq(MktActivitySku::getActivityId, activityId)
                .orderByAsc(MktActivitySku::getId));
    }

    /** 门店当前有效活动（ENABLED 且在时间窗内，命中 TENANT/BRAND/STORE 范围），带 5 分钟本地缓存。 */
    @SuppressWarnings("unchecked")
    public List<MktActivity> activeActivities(Long tenantId, Long brandId, Long storeId) {
        String key = tenantId + ":active:" + (brandId == null ? 0 : brandId) + ":" + storeId;
        List<MktActivity> cached = cache.getActivities(key);
        if (cached != null) return cached;
        LocalDateTime now = LocalDateTime.now();
        LambdaQueryWrapper<MktActivity> qw = new LambdaQueryWrapper<MktActivity>()
                .eq(MktActivity::getTenantId, tenantId)
                .eq(MktActivity::getStatus, "ENABLED")
                .le(MktActivity::getStartTime, now)
                .ge(MktActivity::getEndTime, now);
        qw.and(w -> {
            w.nested(x -> x.eq(MktActivity::getScopeType, "TENANT").eq(MktActivity::getScopeId, tenantId));
            if (brandId != null && brandId > 0) {
                w.or(x -> x.eq(MktActivity::getScopeType, "BRAND").eq(MktActivity::getScopeId, brandId));
            }
            w.or(x -> x.eq(MktActivity::getScopeType, "STORE").eq(MktActivity::getScopeId, storeId));
        });
        qw.orderByDesc(MktActivity::getPriority).orderByAsc(MktActivity::getId);
        List<MktActivity> list = activityMapper.selectList(qw);
        cache.putActivities(key, list);
        return list;
    }

    // ===================== 校验/工具 =====================

    private void validateByTypeWithChildren(MktActivity a, boolean requireOnCreate) {
        String type = a.getActivityType();
        List<MktActivityItem> items = itemsOf(a.getTenantId(), a.getId());
        List<MktActivitySku> skus = skusOf(a.getTenantId(), a.getId());
        JsonNode rule = parse(a.getRuleJson());
        switch (type) {
            case "ITEM_SPECIAL_PRICE":
                if (requireOnCreate || !items.isEmpty()) {
                    boolean ok = false;
                    for (MktActivityItem it : items) {
                        if (isScopeType(it.getItemType()) && it.getActivityPrice() != null
                                && it.getActivityPrice().signum() > 0) ok = true;
                    }
                    if (!ok) throw new BizException(ErrorCode.BAD_REQUEST, "ITEM_SPECIAL_PRICE 需至少 1 条商品范围明细并配置 activityPrice>0");
                }
                break;
            case "COUPON_PACK":
                if (items.isEmpty() || !allCouponItems(items)) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "COUPON_PACK 需至少 1 条 item_type=COUPON 明细");
                }
                for (MktActivityItem it : items) checkCouponRef(a.getTenantId(), it.getItemId(), "券包内券模板");
                break;
            case "COUPON_DIRECTED":
                if (!rule.hasNonNull("couponActivityId")) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "couponActivityId 必填");
                }
                checkCouponRef(a.getTenantId(), rule.get("couponActivityId").asLong(), "定向券模板");
                break;
            case "POINTS_MALL":
                if (requireOnCreate && items.isEmpty()) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "POINTS_MALL 需至少 1 个兑换品明细");
                }
                for (MktActivityItem it : items) {
                    if (!"POINTS_ITEM".equals(it.getItemType())) {
                        throw new BizException(ErrorCode.BAD_REQUEST, "积分商城明细 itemType 必须为 POINTS_ITEM");
                    }
                    if (it.getPointsPrice() == null || it.getPointsPrice() <= 0) {
                        throw new BizException(ErrorCode.BAD_REQUEST, "pointsPrice 必须 > 0");
                    }
                    if ((it.getStockTotal() == null || it.getStockTotal() == 0)
                            && (it.getPerLimit() == null || it.getPerLimit() <= 0)) {
                        throw new BizException(ErrorCode.BAD_REQUEST, "不限库存需设置 perLimit>0");
                    }
                }
                break;
            case "SECKILL":
                if (requireOnCreate && skus.isEmpty()) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "SECKILL 需至少配置 1 个 mkt_activity_sku");
                }
                break;
            case "GROUP_BUY":
                if (requireOnCreate && items.isEmpty()) {
                    throw new BizException(ErrorCode.BAD_REQUEST, "GROUP_BUY 需至少配置 1 个团购商品明细（activityPrice）");
                }
                break;
            default:
                break;
        }
    }

    private boolean isScopeType(String itemType) {
        return "PRODUCT".equals(itemType) || "CATEGORY".equals(itemType) || "ALL".equals(itemType);
    }

    private boolean allCouponItems(List<MktActivityItem> items) {
        for (MktActivityItem it : items) if (!"COUPON".equals(it.getItemType())) return false;
        return true;
    }

    /**
     * 精准营销（COUPON_DIRECTED）引用的券模板校验（DEF-016）：
     * 创建/修改/启用时即校验券模板在当前操作人数据范围内；启用时还要求模板已启用，避免「可创建可启用不可执行」。
     */
    private void validateDirectedCampaignRef(UserContext ctx, MktActivity a, boolean enabling) {
        if (!"COUPON_DIRECTED".equals(a.getActivityType())) return;
        JsonNode rule = parse(a.getRuleJson());
        long couponId = rule == null ? 0L : rule.path("couponActivityId").asLong(0L);
        if (couponId <= 0) return; // 类型/必填校验由 validateByTypeWithChildren 负责
        MktActivity tpl = activityMapper.selectById(couponId);
        if (tpl == null || !a.getTenantId().equals(tpl.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "引用的券模板不存在: " + couponId);
        }
        if (!"COUPON".equals(tpl.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "引用的券模板类型不是 COUPON: " + couponId);
        }
        try {
            requireAccessible(ctx, couponId);
        } catch (BizException e) {
            if (e.getCode() == ErrorCode.FORBIDDEN.getCode()) {
                throw new BizException(ErrorCode.FORBIDDEN, "引用的券模板不在当前数据范围: " + couponId);
            }
            throw e;
        }
        if (enabling && !"ENABLED".equals(tpl.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "引用的券模板未启用: " + couponId);
        }
    }

    private void checkCouponRef(Long tenantId, Long couponActivityId, String label) {
        if (couponActivityId == null || couponActivityId <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, label + " 不能为空");
        }
        MktActivity tpl = activityMapper.selectById(couponActivityId);
        if (tpl == null || !tenantId.equals(tpl.getTenantId()) || !"COUPON".equals(tpl.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, label + " 必须是本租户 type=COUPON 的活动: " + couponActivityId);
        }
    }

    private void replaceItems(MktActivity a, List<ActivityDtos.ItemReq> reqs) {
        itemMapper.delete(new LambdaQueryWrapper<MktActivityItem>().eq(MktActivityItem::getActivityId, a.getId()));
        int sort = 0;
        for (ActivityDtos.ItemReq r : reqs) {
            if (r == null) continue;
            String itemType = r.getItemType() == null ? "" : r.getItemType().trim().toUpperCase();
            if (!ITEM_TYPES.contains(itemType)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "itemType 仅支持 " + ITEM_TYPES);
            }
            MktActivityItem it = new MktActivityItem();
            it.setTenantId(a.getTenantId());
            it.setActivityId(a.getId());
            it.setItemType(itemType);
            it.setItemId(r.getItemId() == null ? 0L : r.getItemId());
            it.setRefType(r.getRefType() == null ? "" : r.getRefType().trim().toUpperCase());
            it.setQty(r.getQty() == null ? 1 : r.getQty());
            if (it.getQty() <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "item qty 必须 > 0");
            it.setActivityPrice(r.getActivityPrice());
            it.setDiscountRate(r.getDiscountRate());
            it.setPointsPrice(r.getPointsPrice() == null ? 0 : r.getPointsPrice());
            it.setCashPrice(r.getCashPrice() == null ? BigDecimal.ZERO : r.getCashPrice());
            int stockTotal = r.getStockTotal() == null ? 0 : Math.max(r.getStockTotal(), 0);
            it.setStockTotal(stockTotal);
            it.setStockLeft(stockTotal);
            it.setPerLimit(r.getPerLimit() == null ? 0 : r.getPerLimit());
            it.setSort(r.getSort() == null ? sort : r.getSort());
            it.setCreatedAt(LocalDateTime.now());
            itemMapper.insert(it);
            sort++;
        }
    }

    private void replaceSkus(MktActivity a, List<ActivityDtos.SkuReq> reqs) {
        skuMapper.delete(new LambdaQueryWrapper<MktActivitySku>().eq(MktActivitySku::getActivityId, a.getId()));
        Set<Long> seen = new HashSet<>();
        for (ActivityDtos.SkuReq r : reqs) {
            if (r == null) continue;
            if (r.getProductId() == null) throw new BizException(ErrorCode.BAD_REQUEST, "SKU 明细 productId 必填");
            if (r.getActivityPrice() == null || r.getActivityPrice().signum() <= 0) {
                throw new BizException(ErrorCode.BAD_REQUEST, "SKU 明细 activityPrice 必须 > 0");
            }
            Long skuId = r.getSkuId() == null ? 0L : r.getSkuId();
            if (!seen.add(skuId)) throw new BizException(ErrorCode.BAD_REQUEST, "SKU 明细 skuId 重复: " + skuId);
            MktActivitySku s = new MktActivitySku();
            s.setTenantId(a.getTenantId());
            s.setActivityId(a.getId());
            s.setProductId(r.getProductId());
            s.setSkuId(skuId);
            s.setActivityPrice(r.getActivityPrice());
            int stockTotal = r.getStockTotal() == null ? 0 : Math.max(r.getStockTotal(), 0);
            s.setStockTotal(stockTotal);
            s.setStockLeft(stockTotal);
            s.setPerLimit(r.getPerLimit() == null || r.getPerLimit() < 1 ? 1 : r.getPerLimit());
            s.setCreatedAt(LocalDateTime.now());
            s.setUpdatedAt(LocalDateTime.now());
            skuMapper.insert(s);
        }
    }

    /** 租户匹配 + 数据范围（ALL/BRAND/STORE/CUSTOM）校验；越权 40301。供本类与同包 CampaignService 复用。 */
    MktActivity requireAccessible(UserContext ctx, Long id) {
        MktActivity a = activityMapper.selectById(id);
        if (a == null || !ctx.getTenantId().equals(a.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "活动不存在: " + id);
        }
        checkScopeWritable(ctx, a.getScopeType(), a.getScopeId());
        return a;
    }

    private String normalizeScope(UserContext ctx, String scopeType, Long scopeId) {
        String s = StringUtils.hasText(scopeType) ? scopeType.trim().toUpperCase() : "TENANT";
        if (!SCOPES.contains(s)) throw new BizException(ErrorCode.BAD_REQUEST, "scopeType 仅支持 TENANT/BRAND/STORE");
        checkScopeWritable(ctx, s, scopeId);
        return s;
    }

    private Long resolveScopeId(UserContext ctx, String scopeType, Long scopeId) {
        if ("TENANT".equals(scopeType)) return ctx.getTenantId();
        if ("BRAND".equals(scopeType)) {
            Long id = scopeId != null && scopeId > 0 ? scopeId : ctx.getBrandId();
            if (id == null || id <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "BRAND 范围需指定 scopeId");
            return id;
        }
        if (scopeId == null || scopeId <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "STORE 范围需指定 scopeId");
        orgLookup.checkStoreAccess(ctx, scopeId);
        return scopeId;
    }

    private void checkScopeWritable(UserContext ctx, String scopeType, Long scopeId) {
        String ds = ctx.getDataScope() == null ? "STORE" : ctx.getDataScope();
        if ("ALL".equals(ds)) return;
        if ("BRAND".equals(ds)) {
            if ("TENANT".equals(scopeType)) throw new BizException(ErrorCode.FORBIDDEN, "品牌管理员不可配置租户级活动");
            if ("BRAND".equals(scopeType) && scopeId != null && scopeId > 0 && !ctx.getBrandId().equals(scopeId)) {
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            }
            if ("STORE".equals(scopeType)) {
                orgLookup.checkStoreAccess(ctx, scopeId);
            }
            return;
        }
        if (!"STORE".equals(scopeType)) throw new BizException(ErrorCode.FORBIDDEN, "门店店长仅可配置本店范围活动");
        if (ctx.getStoreIds() == null || !ctx.getStoreIds().contains(scopeId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
    }

    public ActivityDtos.ActivityVO toVO(MktActivity a, boolean withChildren) {
        ActivityDtos.ActivityVO vo = new ActivityDtos.ActivityVO();
        vo.setId(a.getId());
        vo.setTenantId(a.getTenantId());
        vo.setName(a.getName());
        vo.setActivityType(a.getActivityType());
        vo.setScopeType(a.getScopeType());
        vo.setScopeId(a.getScopeId());
        try {
            vo.setRuleJson(MAPPER.readTree(a.getRuleJson()));
        } catch (Exception e) {
            vo.setRuleJson(a.getRuleJson());
        }
        vo.setStartTime(a.getStartTime());
        vo.setEndTime(a.getEndTime());
        vo.setPriority(a.getPriority());
        vo.setQuotaTotal(a.getQuotaTotal());
        vo.setQuotaUsed(a.getQuotaUsed());
        vo.setStatus(a.getStatus());
        vo.setDescription(a.getDescription());
        vo.setCreatedBy(a.getCreatedBy());
        vo.setCreatedAt(a.getCreatedAt());
        vo.setUpdatedAt(a.getUpdatedAt());
        if (withChildren) {
            vo.setItems(itemsOf(a.getTenantId(), a.getId()));
            vo.setSkus(skusOf(a.getTenantId(), a.getId()));
        }
        return vo;
    }

    public JsonNode parse(String json) {
        try {
            return StringUtils.hasText(json) ? MAPPER.readTree(json) : MAPPER.createObjectNode();
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    public List<ActivityDtos.ActivityTypeVO> activityTypes() {
        List<ActivityDtos.ActivityTypeVO> list = new ArrayList<>();
        for (ActivityTypeEnum t : ActivityTypeEnum.values()) {
            ActivityDtos.ActivityTypeVO vo = new ActivityDtos.ActivityTypeVO();
            vo.setCode(t.name());
            vo.setDesc(t.getDesc());
            vo.setCategory(t.getCategory());
            vo.setPriority(t.getPriority());
            vo.setImplemented(t.isImplemented());
            vo.setRuleTemplate(templateOf(t.name()));
            list.add(vo);
        }
        return list;
    }

    private String templateOf(String code) {
        switch (code) {
            case "COUPON": return "{\"couponType\":\"FIXED\",\"thresholdAmount\":50.00,\"discountAmount\":10.00,\"discountRate\":1.00,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":30,\"perMemberLimit\":2}";
            case "ORDER_FULL_REDUCE": return "{\"thresholdAmount\":60,\"reduceAmount\":10}";
            case "ORDER_FULL_DISCOUNT": return "{\"thresholdAmount\":60,\"discountRate\":0.90}";
            case "ORDER_FULL_GIFT": return "{\"thresholdAmount\":80}";
            case "ITEM_DISCOUNT": return "{\"discountRate\":0.80}";
            case "ITEM_SPECIAL_PRICE": return "{}";
            case "ORDER_REWARD": return "{\"triggerEvent\":\"PAY_SUCCESS\",\"pointsPerYuan\":1,\"growthPerYuan\":1}";
            case "QTY_BUNDLE_PRICE": return "{\"qty\":3,\"bundlePrice\":25.00}";
            case "QTY_DISCOUNT": return "{\"qty\":2,\"discountRate\":0.85}";
            case "QTY_REDUCE": return "{\"qty\":2,\"reduceAmount\":3.00}";
            case "QTY_GIFT": return "{\"qty\":2,\"giftItems\":[{\"productId\":502,\"qty\":1}]}";
            case "NTH_DISCOUNT": return "{\"n\":2,\"discountRate\":0.50}";
            case "NTH_REDUCE": return "{\"n\":2,\"reduceAmount\":5.00}";
            case "ORDER_FULL_AMOUNT_REWARD": return "{\"thresholdAmount\":100,\"scope\":\"CUMULATIVE\",\"rewards\":[{\"type\":\"POINT\",\"points\":20}]}";
            case "ORDER_FULL_TIMES_REWARD": return "{\"times\":3,\"rewards\":[{\"type\":\"COUPON\",\"activityId\":1,\"qty\":1}]}";
            case "ORDER_TIMES_GIFT": return "{\"times\":5,\"giftItems\":[{\"productId\":502,\"qty\":1}]}";
            case "ORDER_FULL_AMOUNT_GIFT": return "{\"thresholdAmount\":100,\"giftItems\":[{\"productId\":503,\"qty\":1}]}";
            case "PAY_IMMEDIATE_REDUCE": return "{\"minAmount\":30,\"reduceAmount\":2}";
            case "SECKILL": return "{\"perLimit\":1,\"stockMode\":\"SKU\"}";
            case "GROUP_BUY": return "{\"teamSize\":2,\"validMinutes\":30,\"perLimit\":1}";
            case "COUPON_DIRECTED": return "{\"segmentId\":1,\"couponActivityId\":1,\"qty\":1,\"channel\":\"SITE\",\"skipGranted\":true,\"scheduleTime\":\"2026-12-20 10:00:00\"}";
            case "COUPON_PACK": return "{\"perMemberLimit\":1}";
            case "POINTS_MALL": return "{}";
            case "TOPUP_FIXED_GIFT": return "{\"tiers\":[{\"payAmount\":100.00,\"giftAmount\":20.00,\"giftPoints\":0,\"giftCoupons\":[]}]}";
            case "TOPUP_FULL_GIFT": return "{\"thresholdAmount\":500.00,\"giftAmount\":60.00,\"giftPoints\":0,\"giftCoupons\":[]}";
            case "NEW_MEMBER_GIFT": return "{\"triggerEvent\":\"REGISTER\",\"oncePerMember\":true,\"rewards\":[{\"type\":\"COUPON\",\"activityId\":2,\"qty\":1},{\"type\":\"POINT\",\"points\":50}]}";
            default: return "{}";
        }
    }
}
