package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.api.trade.TradeApiDtos;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.marketing.dto.OtherDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktPointsExchange;
import com.restaurant.saas.marketing.mapper.MktActivityItemMapper;
import com.restaurant.saas.marketing.mapper.MktActivityMapper;
import com.restaurant.saas.marketing.mapper.MktPointsExchangeMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 积分商城（mkt_activity type=POINTS_MALL + mkt_activity_item POINTS_ITEM + mkt_points_exchange）。 */
@Service
public class PointsMallService {

    private final ActivityService activityService;
    private final MktActivityMapper activityMapper;
    private final MktActivityItemMapper itemMapper;
    private final MktPointsExchangeMapper exchangeMapper;
    private final CouponService couponService;
    private final MemberFeignClient memberFeignClient;
    private final TradeFeignClient tradeFeignClient;

    public PointsMallService(ActivityService activityService, MktActivityMapper activityMapper,
                             MktActivityItemMapper itemMapper, MktPointsExchangeMapper exchangeMapper,
                             CouponService couponService, MemberFeignClient memberFeignClient,
                             TradeFeignClient tradeFeignClient) {
        this.activityService = activityService;
        this.activityMapper = activityMapper;
        this.itemMapper = itemMapper;
        this.exchangeMapper = exchangeMapper;
        this.couponService = couponService;
        this.memberFeignClient = memberFeignClient;
        this.tradeFeignClient = tradeFeignClient;
    }

    public List<MktActivityItem> listItems(UserContext ctx, Long activityId) {
        // 读口径与活动详情一致（DEF-014）：指定活动需可访问；缺省取当前数据范围内可管理的积分商城
        MktActivity activity = activityId != null ? requireAccessibleMall(ctx, activityId) : firstMall(ctx);
        if (activity == null) return new ArrayList<>();
        return itemMapper.selectList(new LambdaQueryWrapper<MktActivityItem>()
                .eq(MktActivityItem::getTenantId, ctx.getTenantId())
                .eq(MktActivityItem::getActivityId, activity.getId())
                .eq(MktActivityItem::getItemType, "POINTS_ITEM")
                .orderByAsc(MktActivityItem::getSort).orderByAsc(MktActivityItem::getId));
    }

    public MktActivityItem addItem(UserContext ctx, Long activityId, OtherDtos.PointsItemReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        // 活动范围校验（DEF-014）：门店/品牌不可维护租户级积分商城明细，越权 40301
        MktActivity activity;
        if (activityId != null) {
            activity = requireAccessibleMall(ctx, activityId);
        } else {
            activity = firstMall(ctx);
            if (activity == null) {
                if (!activityService.listByType(ctx.getTenantId(), "POINTS_MALL").isEmpty()) {
                    throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围：当前无可管理的积分商城活动");
                }
                throw new BizException(ErrorCode.BAD_REQUEST, "请先创建 type=POINTS_MALL 的活动");
            }
        }
        if ("EXPIRED".equals(activity.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "积分商城已过期，不可新增兑换品");
        }
        String refType = req.getRefType() == null ? "" : req.getRefType().trim().toUpperCase();
        if (!"COUPON".equals(refType) && !"PRODUCT".equals(refType) && !"GIFT".equals(refType)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "refType 仅支持 COUPON/PRODUCT/GIFT");
        }
        if (req.getItemId() == null || req.getItemId() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "itemId 必填");
        }
        if (req.getPointsPrice() == null || req.getPointsPrice() <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "pointsPrice 必须 > 0");
        }
        int stockTotal = req.getStockTotal() == null ? 0 : req.getStockTotal();
        if (stockTotal < 0) throw new BizException(ErrorCode.BAD_REQUEST, "stockTotal 不能为负");
        int perLimit = req.getPerLimit() == null ? 0 : req.getPerLimit();
        if (stockTotal == 0 && perLimit <= 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不限库存（stockTotal=0）需设置 perLimit>0");
        }
        if ("COUPON".equals(refType)) {
            MktActivity tpl = activityMapper.selectById(req.getItemId());
            if (tpl == null || !ctx.getTenantId().equals(tpl.getTenantId()) || !"COUPON".equals(tpl.getActivityType())) {
                throw new BizException(ErrorCode.BAD_REQUEST, "COUPON 兑换品需引用本租户券模板活动: " + req.getItemId());
            }
        }
        MktActivityItem it = new MktActivityItem();
        it.setTenantId(ctx.getTenantId());
        it.setActivityId(activity.getId());
        it.setItemType("POINTS_ITEM");
        it.setItemId(req.getItemId());
        it.setRefType(refType);
        it.setQty(req.getQty() == null || req.getQty() < 1 ? 1 : req.getQty());
        it.setPointsPrice(req.getPointsPrice());
        it.setCashPrice(req.getCashPrice() == null ? BigDecimal.ZERO : req.getCashPrice().setScale(2, RoundingMode.HALF_UP));
        it.setStockTotal(stockTotal);
        it.setStockLeft(stockTotal);
        it.setPerLimit(perLimit);
        it.setSort(req.getSort() == null ? 0 : req.getSort());
        it.setCreatedAt(LocalDateTime.now());
        itemMapper.insert(it);
        return it;
    }

    public MktActivityItem updateItem(UserContext ctx, Long itemId, OtherDtos.PointsItemReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        MktActivityItem it = itemMapper.selectById(itemId);
        if (it == null || !ctx.getTenantId().equals(it.getTenantId()) || !"POINTS_ITEM".equals(it.getItemType())) {
            throw new BizException(ErrorCode.NOT_FOUND, "兑换品不存在: " + itemId);
        }
        // 所属积分商城活动需在当前操作人数据范围内（DEF-014）
        MktActivity mall = requireMall(ctx.getTenantId(), it.getActivityId());
        checkMallAccess(ctx, mall);
        if (req.getPointsPrice() != null) {
            if (req.getPointsPrice() <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "pointsPrice 必须 > 0");
            it.setPointsPrice(req.getPointsPrice());
        }
        if (req.getCashPrice() != null) it.setCashPrice(req.getCashPrice().setScale(2, RoundingMode.HALF_UP));
        if (req.getPerLimit() != null) it.setPerLimit(req.getPerLimit());
        if (req.getQty() != null && req.getQty() > 0) it.setQty(req.getQty());
        if (req.getSort() != null) it.setSort(req.getSort());
        if (req.getStockTotal() != null) {
            int oldTotal = it.getStockTotal() == null ? 0 : it.getStockTotal();
            int oldLeft = it.getStockLeft() == null ? 0 : it.getStockLeft();
            if (oldTotal != oldLeft) {
                throw new BizException(ErrorCode.BAD_REQUEST, "已有兑换记录，不可调整 stockTotal");
            }
            if (req.getStockTotal() < 0) throw new BizException(ErrorCode.BAD_REQUEST, "stockTotal 不能为负");
            it.setStockTotal(req.getStockTotal());
            it.setStockLeft(req.getStockTotal());
        }
        itemMapper.updateById(it);
        return it;
    }

    @Transactional
    public OtherDtos.ExchangeVO exchange(UserContext ctx, OtherDtos.ExchangeReq req) {
        if (req == null || req.getItemId() == null) throw new BizException(ErrorCode.BAD_REQUEST, "itemId 必填");
        Long tenantId = ctx.getTenantId();
        Long memberId = req.getMemberId() != null ? req.getMemberId() : ctx.getUserId();
        if (memberId == null || memberId <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "memberId 必填");
        // 会员数据范围校验（DEF-013）：门店仅可为本店会员兑换，品牌限本品牌会员，越权 40301
        assertMemberInScope(ctx, memberId);
        requireMemberExists(tenantId, memberId);
        int qty = req.getQty() == null ? 1 : req.getQty();
        if (qty <= 0 || qty > 99) throw new BizException(ErrorCode.BAD_REQUEST, "qty 需在 1~99");
        MktActivityItem it = itemMapper.selectById(req.getItemId());
        if (it == null || !tenantId.equals(it.getTenantId()) || !"POINTS_ITEM".equals(it.getItemType())) {
            throw new BizException(ErrorCode.NOT_FOUND, "兑换品不存在: " + req.getItemId());
        }
        MktActivity activity = activityMapper.selectById(it.getActivityId());
        if (activity == null || !"POINTS_MALL".equals(activity.getActivityType())) {
            throw new BizException(ErrorCode.NOT_FOUND, "积分商城活动不存在");
        }
        LocalDateTime now = LocalDateTime.now();
        if (!"ENABLED".equals(activity.getStatus()) || now.isBefore(activity.getStartTime()) || now.isAfter(activity.getEndTime())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "积分商城未启用或不在活动时间");
        }
        if (it.getPerLimit() != null && it.getPerLimit() > 0) {
            List<MktPointsExchange> rows = exchangeMapper.selectList(new LambdaQueryWrapper<MktPointsExchange>()
                    .eq(MktPointsExchange::getTenantId, tenantId)
                    .eq(MktPointsExchange::getMemberId, memberId)
                    .eq(MktPointsExchange::getItemId, it.getId())
                    .eq(MktPointsExchange::getStatus, "SUCCESS"));
            int used = 0;
            for (MktPointsExchange r : rows) used += r.getQty() == null ? 0 : r.getQty();
            if (used + qty > it.getPerLimit()) {
                throw new BizException(ErrorCode.BAD_REQUEST, "超过每人限兑 " + it.getPerLimit() + " 件");
            }
        }
        int pointsCost = it.getPointsPrice() * qty;
        BigDecimal cashCost = (it.getCashPrice() == null ? BigDecimal.ZERO : it.getCashPrice())
                .multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
        String exchangeNo = "EX" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS"))
                + UUID.randomUUID().toString().substring(0, 3).toUpperCase();

        // 1) 扣兑换品库存
        int stockRows = itemMapper.deductStock(tenantId, it.getId(), qty);
        if (stockRows == 0) throw new BizException(ErrorCode.STOCK_NOT_ENOUGH, "兑换品库存不足");
        // 2) 扣积分（bizType=EXCHANGE，bizNo=exchangeNo）
        try {
            MemberApiDtos.PointsChangeReq pr = new MemberApiDtos.PointsChangeReq();
            pr.setTenantId(tenantId);
            pr.setMemberId(memberId);
            pr.setDelta(-pointsCost);
            pr.setBizType("EXCHANGE");
            pr.setBizNo(exchangeNo);
            pr.setRemark("积分商城兑换 item=" + it.getId());
            memberFeignClient.pointsChange(pr);
        } catch (Exception e) {
            itemMapper.addStock(tenantId, it.getId(), qty);
            BizException be = FeignErrorUtil.toBiz(e);
            if (be.getCode() == ErrorCode.POINTS_NOT_ENOUGH.getCode()) throw be;
            throw new BizException(ErrorCode.SERVICE_BUSY, "积分扣减失败：" + be.getMessage());
        }
        // 3) 发奖：券 or 兑换码
        long couponInstanceId = 0L;
        String couponCode = null;
        long redeemCodeId = 0L;
        String redeemCode = null;
        try {
            if ("COUPON".equals(it.getRefType())) {
                MarketingApiDtos.GrantResp grant = couponService.grantOne(tenantId, it.getItemId(), memberId,
                        "POINTS_MALL", exchangeNo, 0L, qty);
                if (grant.getInstanceId() != null) couponInstanceId = grant.getInstanceId();
                couponCode = grant.getCode();
            } else {
                TradeApiDtos.RedeemCodeCreateReq cr = new TradeApiDtos.RedeemCodeCreateReq();
                cr.setTenantId(tenantId);
                cr.setBizType("POINTS_MALL");
                cr.setBizNo(exchangeNo);
                cr.setMemberId(memberId);
                cr.setStoreId(0L);
                cr.setExpireTime(now.plusDays(30));
                TradeApiDtos.RedeemCodeVO rv = tradeFeignClient.createRedeemCode(cr);
                if (rv != null) {
                    redeemCodeId = rv.getId() == null ? 0L : rv.getId();
                    redeemCode = rv.getCode();
                }
            }
        } catch (Exception e) {
            // 补偿：退积分 + 回补库存
            try {
                MemberApiDtos.PointsChangeReq back = new MemberApiDtos.PointsChangeReq();
                back.setTenantId(tenantId);
                back.setMemberId(memberId);
                back.setDelta(pointsCost);
                back.setBizType("EXCHANGE_REFUND");
                back.setBizNo(exchangeNo);
                back.setRemark("兑换失败退回积分");
                memberFeignClient.pointsChange(back);
            } catch (Exception ignore) {
                // 补偿失败留给对账
            }
            itemMapper.addStock(tenantId, it.getId(), qty);
            BizException be = FeignErrorUtil.toBiz(e);
            throw new BizException(be.getCode(), "兑换发奖失败：" + be.getMessage());
        }
        // 4) 落兑换记录
        MktPointsExchange ex = new MktPointsExchange();
        ex.setTenantId(tenantId);
        ex.setExchangeNo(exchangeNo);
        ex.setMemberId(memberId);
        ex.setActivityId(activity.getId());
        ex.setItemId(it.getId());
        ex.setQty(qty);
        ex.setPointsCost(pointsCost);
        ex.setCashCost(cashCost);
        ex.setCouponInstanceId(couponInstanceId);
        ex.setRedeemCodeId(redeemCodeId);
        ex.setStatus("SUCCESS");
        ex.setCreatedAt(now);
        exchangeMapper.insert(ex);

        OtherDtos.ExchangeVO vo = new OtherDtos.ExchangeVO();
        vo.setExchangeNo(exchangeNo);
        vo.setItemId(it.getId());
        vo.setQty(qty);
        vo.setPointsCost(pointsCost);
        vo.setCashCost(cashCost);
        vo.setCouponInstanceId(couponInstanceId);
        vo.setCouponCode(couponCode);
        vo.setRedeemCodeId(redeemCodeId);
        vo.setRedeemCode(redeemCode);
        vo.setStatus("SUCCESS");
        return vo;
    }

    private MktActivity requireMall(Long tenantId, Long activityId) {
        MktActivity a = activityMapper.selectById(activityId);
        if (a == null || !tenantId.equals(a.getTenantId()) || !"POINTS_MALL".equals(a.getActivityType())) {
            throw new BizException(ErrorCode.NOT_FOUND, "积分商城活动不存在: " + activityId);
        }
        return a;
    }

    /** 积分商城活动需同时对租户存在且在当前操作人数据范围内（DEF-014）。 */
    private MktActivity requireAccessibleMall(UserContext ctx, Long activityId) {
        MktActivity a = requireMall(ctx.getTenantId(), activityId);
        checkMallAccess(ctx, a);
        return a;
    }

    private void checkMallAccess(UserContext ctx, MktActivity a) {
        try {
            activityService.requireAccessible(ctx, a.getId());
        } catch (BizException e) {
            if (e.getCode() == ErrorCode.FORBIDDEN.getCode()) {
                throw new BizException(ErrorCode.FORBIDDEN, "积分商城活动不在当前数据范围: " + a.getId());
            }
            throw e;
        }
    }

    /** 当前操作人可访问的积分商城：优先启用中的，其次按活动列表可见范围；无可访问活动返回 null。 */
    private MktActivity firstMall(UserContext ctx) {
        PageResult<com.restaurant.saas.marketing.dto.ActivityDtos.ActivityVO> page =
                activityService.page(ctx, 1, 50, "POINTS_MALL", null, null, null);
        List<com.restaurant.saas.marketing.dto.ActivityDtos.ActivityVO> list = page.getList();
        if (list == null || list.isEmpty()) return null;
        Long pick = null;
        for (com.restaurant.saas.marketing.dto.ActivityDtos.ActivityVO vo : list) {
            if ("ENABLED".equals(vo.getStatus())) {
                pick = vo.getId();
                break;
            }
        }
        if (pick == null) pick = list.get(0).getId();
        return activityMapper.selectById(pick);
    }

    /** 会员需在当前操作人数据范围内（ALL 不限；BRAND 本品牌；STORE/CUSTOM 本店注册会员），越权 40301。 */
    private void assertMemberInScope(UserContext ctx, Long memberId) {
        String scope = ctx.getDataScope();
        if (scope == null || "ALL".equals(scope)) return;
        List<Long> allowed;
        if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() == null) throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
            try {
                allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), ctx.getBrandId(), null, 5000);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
        } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) {
                throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
            }
            try {
                allowed = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null, ctx.getStoreIds(), 5000);
            } catch (Exception e) {
                throw FeignErrorUtil.toBiz(e);
            }
        } else {
            throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
        }
        if (allowed == null || !allowed.contains(memberId)) {
            throw new BizException(ErrorCode.FORBIDDEN, "会员超出数据范围");
        }
    }

    /** 会员必须存在且启用（DEF-013/015 同源校验）。 */
    private void requireMemberExists(Long tenantId, Long memberId) {
        MemberApiDtos.MemberBrief m;
        try {
            m = memberFeignClient.getMember(memberId, tenantId);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        if (m == null || m.getId() == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "会员不存在: " + memberId);
        }
        if (m.getStatus() != null && m.getStatus() != 1) {
            throw new BizException(ErrorCode.BAD_REQUEST, "会员已停用: " + memberId);
        }
    }
}
