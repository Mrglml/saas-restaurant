package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.pay.PayApiDtos;
import com.restaurant.saas.api.pay.PayFeignClient;
import com.restaurant.saas.api.product.ProductApiDtos;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeGroupBuyGroup;
import com.restaurant.saas.trade.entity.TradeGroupBuyMember;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.entity.TradeOrderPromo;
import com.restaurant.saas.trade.mapper.TradeGroupBuyGroupMapper;
import com.restaurant.saas.trade.mapper.TradeGroupBuyMemberMapper;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 拼团：marketing 的 GROUP_BUY 活动快照（teamSize/validMinutes/perLimit + 商品活动价）→ 开团/参团按活动价落单。
 * 团名额用条件更新（joined+1，满员同语句置 SUCCESS）；订单校验走 trade_order（GROUP_BUY 类型）。
 */
@Service
public class GroupBuyService {
    private static final Logger log = LoggerFactory.getLogger(GroupBuyService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final TradeGroupBuyGroupMapper groupMapper;
    private final TradeGroupBuyMemberMapper groupMemberMapper;
    private final TradeOrderMapper orderMapper;
    private final TradeSupport support;
    private final OrderTxService txService;
    private final TradeCalcService calcService;
    private final OrgLookupService orgLookup;
    private final MarketingFeignClient marketingFeignClient;
    private final ProductFeignClient productFeignClient;
    private final PayFeignClient payFeignClient;

    @Value("${saas.trade.close-expired-enabled:true}")
    private boolean expireEnabled;

    public GroupBuyService(TradeGroupBuyGroupMapper groupMapper, TradeGroupBuyMemberMapper groupMemberMapper,
                           TradeOrderMapper orderMapper, TradeSupport support, OrderTxService txService,
                           TradeCalcService calcService, OrgLookupService orgLookup,
                           MarketingFeignClient marketingFeignClient, ProductFeignClient productFeignClient,
                           PayFeignClient payFeignClient) {
        this.groupMapper = groupMapper;
        this.groupMemberMapper = groupMemberMapper;
        this.orderMapper = orderMapper;
        this.support = support;
        this.txService = txService;
        this.calcService = calcService;
        this.orgLookup = orgLookup;
        this.marketingFeignClient = marketingFeignClient;
        this.productFeignClient = productFeignClient;
        this.payFeignClient = payFeignClient;
    }

    // ===================== 开团 =====================

    public TradeDtos.GroupBuyGroupVO createGroup(UserContext ctx, TradeDtos.GroupBuyCreateReq req) {
        if (req == null || req.getActivityId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "activityId 必填");
        }
        Long tenantId = ctx.getTenantId();
        support.assertMemberAccess(ctx, req.getMemberId());
        long memberId = resolveMember(ctx, req.getMemberId());
        int qty = req.getQty() == null ? 1 : req.getQty();
        if (qty <= 0 || qty > 999) throw new BizException(ErrorCode.BAD_REQUEST, "qty(1~999) 非法");

        MarketingApiDtos.ActivitySnapshot snap = snapshot(tenantId, req.getActivityId());
        validateActivity(snap);
        JsonNode rule = parseRule(snap.getRuleJson());
        int teamSize = rule.path("teamSize").asInt(2);
        if (teamSize < 2) teamSize = 2;
        int validMinutes = rule.path("validMinutes").asInt(30);
        if (validMinutes <= 0) validMinutes = 30;
        int perLimit = rule.path("perLimit").asInt(0);
        if (perLimit > 0 && qty > perLimit) {
            throw new BizException(ErrorCode.BAD_REQUEST, "超过每人限购 " + perLimit + " 件");
        }
        memberLimitCheck(tenantId, memberId, snap.getId(), qty, perLimit);

        Pick pick = pickItem(snap, req.getProductId());
        if (pick == null) throw new BizException(ErrorCode.BAD_REQUEST, "拼团活动未配置商品或商品不在活动范围");
        long storeId = resolveStoreId(ctx, snap, req.getStoreId());
        assertScopedStore(ctx, snap, storeId);
        if (storeId > 0) orgLookup.requireStore(tenantId, storeId);
        BigDecimal price = TradeSupport.scale2(pick.activityPrice);
        ProdInfo info = prodInfo(tenantId, storeId, pick.productId, qty);
        BigDecimal origin = info.originPrice != null && info.originPrice.compareTo(price) > 0 ? info.originPrice : price;
        BigDecimal totalAmount = TradeSupport.scale2(origin.multiply(BigDecimal.valueOf(qty)));
        BigDecimal payable = TradeSupport.scale2(price.multiply(BigDecimal.valueOf(qty)));
        BigDecimal promoAmount = TradeSupport.scale2(totalAmount.subtract(payable));
        if (promoAmount.signum() < 0) {
            promoAmount = TradeSupport.scale2(null);
            totalAmount = payable;
        }

        String orderNo = support.nextOrderNo();
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime orderExpire = now.plusMinutes(support.expireMinutes());
        String payNo = support.payNoOf(orderNo);

        boolean stockReserved = reserveStock(tenantId, storeId, orderNo, pick.productId, qty);
        boolean paymentCreated = false;
        try {
            createPayment(tenantId, payNo, orderNo, payable, storeId, memberId);
            paymentCreated = true;

            String stepsJson = JsonUtil.toJson(buildSteps(snap.getId(), snap.getName(), "GROUP_BUY", totalAmount, promoAmount));
            TradeOrder order = buildOrder(orderNo, tenantId, storeId, memberId, snap.getId(), qty,
                    totalAmount, promoAmount, payable, now, orderExpire, stepsJson,
                    TradeSupport.sha256("GROUP_BUY|" + snap.getId() + "|" + pick.productId + "|" + qty + "|" + memberId + "|" + storeId));
            TradeOrderItem item = buildItem(tenantId, pick.productId, info, origin, price, qty, payable, now);
            TradeOrderPromo promo = buildPromo(tenantId, snap.getId(), snap.getName(), promoAmount, now);

            TradeGroupBuyGroup group = new TradeGroupBuyGroup();
            group.setTenantId(tenantId);
            group.setActivityId(snap.getId());
            group.setLeaderMemberId(memberId);
            group.setTeamSize(teamSize);
            group.setJoined(1);
            group.setStatus("OPEN");
            group.setExpireTime(now.plusMinutes(validMinutes));
            group.setLeaderOrderNo(orderNo);
            group.setCreatedAt(now);
            group.setUpdatedAt(now);

            TradeGroupBuyMember member = new TradeGroupBuyMember();
            member.setTenantId(tenantId);
            member.setMemberId(memberId);
            member.setOrderNo(orderNo);
            member.setIsLeader(1);
            member.setCreatedAt(now);

            txService.insertGroupWithOrder(group, order, item, promo, member);

            TradeDtos.GroupBuyGroupVO vo = toGroupVO(groupMapper.selectById(group.getId()), snap, true);
            vo.setOrderNo(orderNo);
            vo.setPayNo(payNo);
            vo.setPayableAmount(payable);
            vo.setPayStatus("INIT");
            return vo;
        } catch (RuntimeException e) {
            if (paymentCreated) support.closePaymentQuietly(tenantId, payNo);
            if (stockReserved) support.releaseStockQuietly(tenantId, storeId, orderNo, pick.productId, qty);
            if (e instanceof BizException) throw (BizException) e;
            log.error("开团失败 activityId={}", snap.getId(), e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "开团失败，请稍后重试");
        }
    }

    // ===================== 参团 =====================

    public TradeDtos.GroupBuyGroupVO joinGroup(UserContext ctx, Long id, TradeDtos.GroupBuyJoinReq req) {
        if (id == null) throw new BizException(ErrorCode.BAD_REQUEST, "团 id 必填");
        Long tenantId = ctx.getTenantId();
        support.assertMemberAccess(ctx, req == null ? null : req.getMemberId());
        long memberId = resolveMember(ctx, req == null ? null : req.getMemberId());
        int qty = req == null || req.getQty() == null ? 1 : req.getQty();
        if (qty <= 0 || qty > 999) throw new BizException(ErrorCode.BAD_REQUEST, "qty(1~999) 非法");

        TradeGroupBuyGroup group = groupMapper.selectById(id);
        if (group == null || !tenantId.equals(group.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "拼团不存在: " + id);
        }
        LocalDateTime now = LocalDateTime.now();
        if ("OPEN".equals(group.getStatus()) && group.getExpireTime() != null && group.getExpireTime().isBefore(now)) {
            groupMapper.update(null, new LambdaUpdateWrapper<TradeGroupBuyGroup>()
                    .eq(TradeGroupBuyGroup::getId, id).eq(TradeGroupBuyGroup::getStatus, "OPEN")
                    .set(TradeGroupBuyGroup::getStatus, "EXPIRED")
                    .set(TradeGroupBuyGroup::getUpdatedAt, now));
            throw new BizException(ErrorCode.GROUP_BUY_FULL_OR_EXPIRED, "该团已过期");
        }
        if (!"OPEN".equals(group.getStatus())) {
            String msg = "SUCCESS".equals(group.getStatus()) ? "该团已拼满"
                    : ("EXPIRED".equals(group.getStatus()) ? "该团已过期" : "该团已结束");
            throw new BizException(ErrorCode.GROUP_BUY_FULL_OR_EXPIRED, msg);
        }
        Integer joined = groupMemberMapper.selectCount(new LambdaQueryWrapper<TradeGroupBuyMember>()
                .eq(TradeGroupBuyMember::getGroupId, id).eq(TradeGroupBuyMember::getMemberId, memberId));
        if (joined != null && joined > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "您已参加该团");
        }

        MarketingApiDtos.ActivitySnapshot snap = snapshot(tenantId, group.getActivityId());
        if (!"ENABLED".equals(snap.getStatus()) || snap.getStartTime() == null || snap.getEndTime() == null
                || now.isBefore(snap.getStartTime()) || now.isAfter(snap.getEndTime())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "拼团活动未开始/已结束/未启用");
        }
        JsonNode rule = parseRule(snap.getRuleJson());
        int perLimit = rule.path("perLimit").asInt(0);
        if (perLimit > 0 && qty > perLimit) {
            throw new BizException(ErrorCode.BAD_REQUEST, "超过每人限购 " + perLimit + " 件");
        }
        memberLimitCheck(tenantId, memberId, snap.getId(), qty, perLimit);

        Pick pick = pickItem(snap, req == null ? null : req.getProductId());
        if (pick == null) throw new BizException(ErrorCode.BAD_REQUEST, "拼团活动未配置商品或商品不在活动范围");
        long storeId = resolveStoreId(ctx, snap, req == null ? null : req.getStoreId());
        assertScopedStore(ctx, snap, storeId);
        if (storeId > 0) orgLookup.requireStore(tenantId, storeId);
        BigDecimal price = TradeSupport.scale2(pick.activityPrice);
        ProdInfo info = prodInfo(tenantId, storeId, pick.productId, qty);
        BigDecimal origin = info.originPrice != null && info.originPrice.compareTo(price) > 0 ? info.originPrice : price;
        BigDecimal totalAmount = TradeSupport.scale2(origin.multiply(BigDecimal.valueOf(qty)));
        BigDecimal payable = TradeSupport.scale2(price.multiply(BigDecimal.valueOf(qty)));
        BigDecimal promoAmount = TradeSupport.scale2(totalAmount.subtract(payable));
        if (promoAmount.signum() < 0) {
            promoAmount = TradeSupport.scale2(null);
            totalAmount = payable;
        }

        String orderNo = support.nextOrderNo();
        LocalDateTime orderExpire = now.plusMinutes(support.expireMinutes());
        String payNo = support.payNoOf(orderNo);

        boolean stockReserved = reserveStock(tenantId, storeId, orderNo, pick.productId, qty);
        boolean paymentCreated = false;
        try {
            createPayment(tenantId, payNo, orderNo, payable, storeId, memberId);
            paymentCreated = true;

            String stepsJson = JsonUtil.toJson(buildSteps(snap.getId(), snap.getName(), "GROUP_BUY", totalAmount, promoAmount));
            TradeOrder order = buildOrder(orderNo, tenantId, storeId, memberId, snap.getId(), qty,
                    totalAmount, promoAmount, payable, now, orderExpire, stepsJson,
                    TradeSupport.sha256("GROUP_BUY|" + snap.getId() + "|" + pick.productId + "|" + qty + "|" + memberId + "|" + storeId + "|" + id));
            TradeOrderItem item = buildItem(tenantId, pick.productId, info, origin, price, qty, payable, now);
            TradeOrderPromo promo = buildPromo(tenantId, snap.getId(), snap.getName(), promoAmount, now);

            TradeGroupBuyMember member = new TradeGroupBuyMember();
            member.setTenantId(tenantId);
            member.setMemberId(memberId);
            member.setOrderNo(orderNo);
            member.setIsLeader(0);
            member.setCreatedAt(now);

            try {
                txService.joinGroup(group, order, item, promo, member);
            } catch (DuplicateKeyException dup) {
                throw new BizException(ErrorCode.BAD_REQUEST, "您已参加该团");
            }
            TradeDtos.GroupBuyGroupVO vo = toGroupVO(groupMapper.selectById(id), snap, true);
            vo.setOrderNo(orderNo);
            vo.setPayNo(payNo);
            vo.setPayableAmount(payable);
            vo.setPayStatus("INIT");
            return vo;
        } catch (RuntimeException e) {
            if (paymentCreated) support.closePaymentQuietly(tenantId, payNo);
            if (stockReserved) support.releaseStockQuietly(tenantId, storeId, orderNo, pick.productId, qty);
            if (e instanceof BizException) throw (BizException) e;
            log.error("参团失败 groupId={}", id, e);
            throw new BizException(ErrorCode.INTERNAL_ERROR, "参团失败，请稍后重试");
        }
    }

    // ===================== 查询 / 过期 =====================

    public TradeDtos.GroupBuyGroupVO getGroup(UserContext ctx, Long id) {
        TradeGroupBuyGroup group = groupMapper.selectById(id);
        if (group == null || !ctx.getTenantId().equals(group.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "拼团不存在: " + id);
        }
        MarketingApiDtos.ActivitySnapshot snap = null;
        try {
            snap = marketingFeignClient.activitySnapshot(group.getActivityId(), group.getTenantId());
        } catch (Exception e) {
            log.warn("查询拼团活动快照失败 activityId={} err={}", group.getActivityId(), e.getMessage());
        }
        if (snap != null) {
            if ("STORE".equals(snap.getScopeType())) {
                if (snap.getScopeId() == null) throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
                support.assertStoreAccess(ctx, snap.getScopeId());
            } else if ("BRAND".equals(snap.getScopeType())) {
                support.assertBrandAccess(ctx, snap.getScopeId());
            }
        }
        return toGroupVO(group, snap, true);
    }

    @Scheduled(fixedDelayString = "${saas.trade.close-expired-interval-ms:60000}")
    public void expireJob() {
        if (!expireEnabled) return;
        Runnable task = this::expireOnce;
        if (distributedLock == null) {
            task.run();
            return;
        }
        if (!distributedLock.runWithLock("trade-groupbuy-expire", 60000L, task)) {
            log.debug("拼团过期任务未获取到分布式锁，跳过本轮");
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.restaurant.saas.framework.redis.DistributedLock distributedLock;

    private void expireOnce() {
        try {
            int n = groupMapper.expireAll();
            if (n > 0) log.info("拼团过期处理 {} 个", n);
        } catch (Exception e) {
            log.warn("拼团过期任务异常: {}", e.getMessage());
        }
    }

    // ===================== 内部工具 =====================

    private static class Pick {
        Long productId;
        BigDecimal activityPrice;
    }

    private static class ProdInfo {
        String name;
        String spec;
        BigDecimal originPrice;
    }

    private long resolveMember(UserContext ctx, Long reqMemberId) {
        long memberId = reqMemberId != null && reqMemberId > 0 ? reqMemberId
                : (ctx.getUserId() == null ? 0L : ctx.getUserId());
        if (memberId <= 0) throw new BizException(ErrorCode.UNAUTHORIZED, "需登录会员操作");
        return memberId;
    }

    private MarketingApiDtos.ActivitySnapshot snapshot(Long tenantId, Long activityId) {
        MarketingApiDtos.ActivitySnapshot snap;
        try {
            snap = marketingFeignClient.activitySnapshot(activityId, tenantId);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (snap == null || snap.getId() == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "活动不存在: " + activityId);
        }
        return snap;
    }

    private void validateActivity(MarketingApiDtos.ActivitySnapshot snap) {
        if (!"GROUP_BUY".equals(snap.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "活动不是拼团类型");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!"ENABLED".equals(snap.getStatus()) || snap.getStartTime() == null || snap.getEndTime() == null
                || now.isBefore(snap.getStartTime()) || now.isAfter(snap.getEndTime())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "拼团活动未开始/已结束/未启用");
        }
    }

    private JsonNode parseRule(String ruleJson) {
        if (!StringUtils.hasText(ruleJson)) return MAPPER.createObjectNode();
        try {
            return MAPPER.readTree(ruleJson);
        } catch (Exception e) {
            return MAPPER.createObjectNode();
        }
    }

    private Pick pickItem(MarketingApiDtos.ActivitySnapshot snap, Long reqProductId) {
        List<MarketingApiDtos.ItemSnap> items = snap.getItems() == null ? Collections.emptyList() : snap.getItems();
        if (reqProductId != null) {
            for (MarketingApiDtos.ItemSnap it : items) {
                if (it.getItemId() != null && it.getItemId().equals(reqProductId) && it.getActivityPrice() != null) {
                    return pick(reqProductId, it.getActivityPrice());
                }
            }
            for (MarketingApiDtos.ItemSnap it : items) {
                if (("ALL".equals(it.getItemType()) || "CATEGORY".equals(it.getItemType())) && it.getActivityPrice() != null) {
                    return pick(reqProductId, it.getActivityPrice());
                }
            }
            return null;
        }
        for (MarketingApiDtos.ItemSnap it : items) {
            if ("PRODUCT".equals(it.getItemType()) && it.getItemId() != null && it.getItemId() > 0
                    && it.getActivityPrice() != null) {
                return pick(it.getItemId(), it.getActivityPrice());
            }
        }
        return null;
    }

    private Pick pick(Long productId, BigDecimal activityPrice) {
        Pick p = new Pick();
        p.productId = productId;
        p.activityPrice = activityPrice;
        return p;
    }

    /** 交易写路径门店范围：非 ALL 账号必须有可访问门店；活动适用门店必须覆盖下单门店；越权 40301。 */
    private void assertScopedStore(UserContext ctx, MarketingApiDtos.ActivitySnapshot snap, long storeId) {
        if (storeId > 0) {
            support.assertStoreAccess(ctx, storeId);
        } else if (!"ALL".equals(ctx.getDataScope())) {
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        support.assertActivityCoversStore(snap, storeId);
    }

    private long resolveStoreId(UserContext ctx, MarketingApiDtos.ActivitySnapshot snap, Long reqStoreId) {
        if (reqStoreId != null && reqStoreId > 0) return reqStoreId;
        if ("STORE".equals(snap.getScopeType()) && snap.getScopeId() != null) return snap.getScopeId();
        String ds = ctx.getDataScope();
        if (("STORE".equals(ds) || "CUSTOM".equals(ds)) && ctx.getStoreIds() != null && !ctx.getStoreIds().isEmpty()) {
            return ctx.getStoreIds().get(0);
        }
        return 0L;
    }

    private ProdInfo prodInfo(Long tenantId, long storeId, Long productId, int qty) {
        ProdInfo info = new ProdInfo();
        info.name = "拼团商品#" + productId;
        info.spec = "";
        if (storeId <= 0) return info;
        TradeDtos.OrderItemReq item = new TradeDtos.OrderItemReq();
        item.setProductId(productId);
        item.setSkuId(0L);
        item.setQty(qty);
        List<TradeDtos.OrderItemReq> items = new ArrayList<>();
        items.add(item);
        List<ProductApiDtos.PriceItem> ps = calcService.price(tenantId, storeId, items);
        if (ps != null && !ps.isEmpty() && ps.get(0) != null) {
            if (ps.get(0).getProductName() != null) info.name = ps.get(0).getProductName();
            if (ps.get(0).getSpec() != null) info.spec = ps.get(0).getSpec();
            info.originPrice = ps.get(0).getEffectivePrice();
        }
        return info;
    }

    private void memberLimitCheck(Long tenantId, long memberId, Long activityId, int addQty, int perLimit) {
        if (perLimit <= 0) return;
        Integer cnt = orderMapper.selectCount(new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getTenantId, tenantId)
                .eq(TradeOrder::getMemberId, memberId)
                .eq(TradeOrder::getOrderType, "GROUP_BUY")
                .eq(TradeOrder::getActivityId, activityId)
                .ne(TradeOrder::getStatus, "CLOSED"));
        if (cnt != null && cnt + addQty > perLimit) {
            throw new BizException(ErrorCode.BAD_REQUEST, "超过每人限购 " + perLimit + " 件");
        }
    }

    private boolean reserveStock(Long tenantId, long storeId, String bizNo, Long productId, int qty) {
        if (storeId <= 0) return false;
        try {
            ProductApiDtos.StockOpReq sreq = new ProductApiDtos.StockOpReq();
            sreq.setTenantId(tenantId);
            sreq.setStoreId(storeId);
            sreq.setBizNo(bizNo);
            ProductApiDtos.Item si = new ProductApiDtos.Item();
            si.setProductId(productId);
            si.setSkuId(0L);
            si.setQty(qty);
            List<ProductApiDtos.Item> its = new ArrayList<>();
            its.add(si);
            sreq.setItems(its);
            ProductApiDtos.StockOpResult res = productFeignClient.reserve(sreq);
            if (res == null || !Boolean.TRUE.equals(res.getSuccess())) {
                throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "库存不足");
            }
            return true;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
    }

    private void createPayment(Long tenantId, String payNo, String orderNo, BigDecimal amount, long storeId, long memberId) {
        PayApiDtos.PaymentCreateReq preq = new PayApiDtos.PaymentCreateReq();
        preq.setTenantId(tenantId);
        preq.setPayNo(payNo);
        preq.setBizType("ORDER");
        preq.setBizNo(orderNo);
        preq.setAmount(amount);
        preq.setStoreId(storeId);
        preq.setMemberId(memberId);
        try {
            payFeignClient.createPayment(preq);
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
    }

    private TradeOrder buildOrder(String orderNo, Long tenantId, long storeId, long memberId, Long activityId, int qty,
                                  BigDecimal totalAmount, BigDecimal promoAmount, BigDecimal payable, LocalDateTime now,
                                  LocalDateTime expireTime, String stepsJson, String reqHash) {
        TradeOrder order = new TradeOrder();
        order.setTenantId(tenantId);
        order.setOrderNo(orderNo);
        order.setIdempotentToken("GB-" + orderNo);
        order.setRequestHash(reqHash);
        order.setCalcHash(reqHash);
        order.setStoreId(storeId);
        order.setBrandId(0L);
        order.setMemberId(memberId);
        order.setOrderType("GROUP_BUY");
        order.setActivityId(activityId);
        order.setGroupId(0L);
        order.setStatus("CREATED");
        order.setTotalAmount(totalAmount);
        order.setPromoAmount(promoAmount);
        order.setCouponAmount(TradeSupport.scale2(null));
        order.setPointsAmount(TradeSupport.scale2(null));
        order.setPayableAmount(payable);
        order.setPaidAmount(TradeSupport.scale2(null));
        order.setCouponInstanceId(0L);
        order.setUsedPoints(0);
        order.setCalcStepsJson(stepsJson);
        order.setExpireTime(expireTime);
        order.setCloseReason("");
        order.setStockSettled(0);
        order.setMqPublished(0);
        order.setReleaseDone(0);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        return order;
    }

    private TradeOrderItem buildItem(Long tenantId, Long productId, ProdInfo info, BigDecimal origin, BigDecimal price,
                                     int qty, BigDecimal payable, LocalDateTime now) {
        TradeOrderItem item = new TradeOrderItem();
        item.setTenantId(tenantId);
        item.setProductId(productId);
        item.setSkuId(0L);
        item.setProductName(TradeSupport.truncate(info.name, 128));
        item.setSpec(TradeSupport.truncate(info.spec, 64));
        item.setUnitPrice(TradeSupport.scale2(origin));
        item.setPromoUnitPrice(TradeSupport.scale2(price));
        item.setFinalUnitPrice(TradeSupport.scale2(price));
        item.setQty(qty);
        item.setAmount(TradeSupport.scale2(payable));
        item.setIsGift(0);
        item.setJoinMemberDiscount(0);
        item.setCreatedAt(now);
        return item;
    }

    private TradeOrderPromo buildPromo(Long tenantId, Long activityId, String activityName, BigDecimal promoAmount,
                                       LocalDateTime now) {
        TradeOrderPromo promo = new TradeOrderPromo();
        promo.setTenantId(tenantId);
        promo.setPromoStage("ITEM_PRICE");
        promo.setPromoType("GROUP_BUY");
        promo.setActivityId(activityId);
        promo.setCouponInstanceId(0L);
        promo.setTitle(TradeSupport.truncate(activityName == null ? "拼团活动" : activityName, 128));
        promo.setDiscountAmount(TradeSupport.scale2(promoAmount));
        promo.setCreatedAt(now);
        return promo;
    }

    private List<MarketingApiDtos.Step> buildSteps(Long activityId, String activityName, String type,
                                                   BigDecimal base, BigDecimal discount) {
        MarketingApiDtos.StepHit hit = new MarketingApiDtos.StepHit();
        hit.setActivityId(activityId);
        hit.setType(type);
        hit.setTitle(activityName == null ? "拼团活动" : activityName);
        hit.setDiscountAmount(TradeSupport.scale2(discount));
        MarketingApiDtos.Step step = new MarketingApiDtos.Step();
        step.setStage("ITEM_PRICE");
        step.setBase(TradeSupport.scale2(base));
        step.setDiscount(TradeSupport.scale2(discount));
        step.setAfter(TradeSupport.scale2(TradeSupport.scale2(base).subtract(TradeSupport.scale2(discount))));
        step.setHits(Collections.singletonList(hit));
        List<MarketingApiDtos.Step> steps = new ArrayList<>();
        steps.add(step);
        return steps;
    }

    private TradeDtos.GroupBuyGroupVO toGroupVO(TradeGroupBuyGroup g, MarketingApiDtos.ActivitySnapshot snap, boolean withMembers) {
        TradeDtos.GroupBuyGroupVO vo = new TradeDtos.GroupBuyGroupVO();
        vo.setId(g.getId());
        vo.setTenantId(g.getTenantId());
        vo.setActivityId(g.getActivityId());
        vo.setActivityName(snap == null ? null : snap.getName());
        vo.setTeamSize(g.getTeamSize());
        vo.setJoined(g.getJoined());
        int team = g.getTeamSize() == null ? 0 : g.getTeamSize();
        int joined = g.getJoined() == null ? 0 : g.getJoined();
        vo.setNeed(Math.max(0, team - joined));
        vo.setStatus(g.getStatus());
        vo.setExpireTime(g.getExpireTime());
        vo.setLeaderMemberId(g.getLeaderMemberId());
        vo.setLeaderOrderNo(g.getLeaderOrderNo());
        vo.setCreatedAt(g.getCreatedAt());
        if (withMembers) {
            List<TradeGroupBuyMember> ms = groupMemberMapper.selectList(new LambdaQueryWrapper<TradeGroupBuyMember>()
                    .eq(TradeGroupBuyMember::getGroupId, g.getId()).orderByAsc(TradeGroupBuyMember::getId));
            for (TradeGroupBuyMember m : ms) {
                TradeDtos.GroupBuyMemberVO mv = new TradeDtos.GroupBuyMemberVO();
                mv.setMemberId(m.getMemberId());
                mv.setOrderNo(m.getOrderNo());
                mv.setIsLeader(m.getIsLeader());
                mv.setCreatedAt(m.getCreatedAt());
                vo.getMembers().add(mv);
            }
        }
        return vo;
    }
}
