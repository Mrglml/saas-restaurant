package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktRewardRecord;
import com.restaurant.saas.marketing.mapper.MktRewardRecordMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 奖励发放：事件 → 规则评估 → 幂等发奖（mkt_reward_record 唯一键）。
 * 支持 ORDER_REWARD / ORDER_FULL_AMOUNT_REWARD / ORDER_FULL_TIMES_REWARD 及事件型奖励（REGISTER/OPEN_CARD/...）。
 */
@Service
public class RewardService {
    private static final Logger log = LoggerFactory.getLogger(RewardService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> PAY_REWARD_TYPES = new HashSet<>(Arrays.asList(
            "ORDER_REWARD", "ORDER_FULL_AMOUNT_REWARD", "ORDER_FULL_TIMES_REWARD"));

    private final ActivityService activityService;
    private final CouponService couponService;
    private final MemberFeignClient memberFeignClient;
    private final MktRewardRecordMapper rewardRecordMapper;
    private final OrgLookupService orgLookup;

    public RewardService(ActivityService activityService, CouponService couponService,
                         MemberFeignClient memberFeignClient, MktRewardRecordMapper rewardRecordMapper,
                         OrgLookupService orgLookup) {
        this.activityService = activityService;
        this.couponService = couponService;
        this.memberFeignClient = memberFeignClient;
        this.rewardRecordMapper = rewardRecordMapper;
        this.orgLookup = orgLookup;
    }

    // ===================== 事件触发发奖（内部接口） =====================

    public MarketingApiDtos.DispatchResp dispatch(MarketingApiDtos.DispatchReq req) {
        if (req == null || req.getTenantId() == null || !StringUtils.hasText(req.getEventType())
                || !StringUtils.hasText(req.getBizKey())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId/eventType/bizKey 必填");
        }
        MarketingApiDtos.DispatchResp resp = new MarketingApiDtos.DispatchResp();
        resp.setHandled(false);
        resp.setOrderRewardApplied(false);
        Long tenantId = req.getTenantId();
        Long memberId = req.getMemberId();
        if (memberId == null || memberId <= 0) {
            return resp;
        }
        Long brandId = req.getBrandId();
        long storeId = req.getStoreId() == null ? 0L : req.getStoreId();
        if ((brandId == null || brandId <= 0) && storeId > 0) {
            try {
                OrgStoreDTO store = orgLookup.requireStore(tenantId, storeId);
                brandId = store.getBrandId();
            } catch (Exception e) {
                log.warn("dispatch 查询门店失败 storeId={}, 仅按 TENANT 范围匹配", storeId);
            }
        }
        List<MktActivity> actives = activityService.activeActivities(tenantId, brandId, storeId);
        for (MktActivity a : actives) {
            if (!matchesEvent(a, req)) continue;
            if (!conditionMet(a, req)) continue;
            String bizType = req.getEventType();
            MktRewardRecord existing = findRecord(tenantId, memberId, a.getId(), req.getBizKey());
            if (existing != null) {
                if ("PAY_SUCCESS".equals(req.getEventType()) && "ORDER_REWARD".equals(a.getActivityType())) {
                    resp.setOrderRewardApplied(true);
                }
                continue;
            }
            if (oncePerMember(a) && alreadyAwarded(tenantId, memberId, a.getId())) {
                continue;
            }
            MarketingApiDtos.AppliedReward applied = executeReward(a, req, bizType);
            resp.getApplied().add(applied);
            if ("PAY_SUCCESS".equals(req.getEventType()) && "ORDER_REWARD".equals(a.getActivityType())) {
                resp.setOrderRewardApplied(true);
            }
        }
        resp.setHandled(!resp.getApplied().isEmpty());
        return resp;
    }

    private boolean matchesEvent(MktActivity a, MarketingApiDtos.DispatchReq req) {
        String type = a.getActivityType();
        String event = req.getEventType();
        if ("PAY_SUCCESS".equals(event)) {
            return PAY_REWARD_TYPES.contains(type);
        }
        String trigger = triggerOf(a);
        if ("ORDER_FULL_AMOUNT_REWARD".equals(type) && "FULL_AMOUNT".equals(event)) return true;
        if ("ORDER_FULL_TIMES_REWARD".equals(type) && "FULL_TIMES".equals(event)) return true;
        return event.equals(trigger);
    }

    private String triggerOf(MktActivity a) {
        JsonNode rule = activityService.parse(a.getRuleJson());
        String t = rule.path("triggerEvent").asText("");
        if (StringUtils.hasText(t)) return t;
        switch (a.getActivityType()) {
            case "NEW_MEMBER_GIFT": return "REGISTER";
            case "OPEN_CARD_GIFT": return "OPEN_CARD";
            case "JOIN_MEMBER_GIFT": return "JOIN_MEMBER";
            case "ORDER_REWARD": return "PAY_SUCCESS";
            case "ORDER_FULL_AMOUNT_REWARD": return "FULL_AMOUNT";
            case "ORDER_FULL_TIMES_REWARD": return "FULL_TIMES";
            case "SIGN_IN": return "SIGN_IN";
            case "INVITE_TASK": return "INVITE_REGISTER";
            case "REVIEW_REWARD": return "REVIEW";
            case "FESTIVAL_GIFT": return "FESTIVAL";
            default: return "";
        }
    }

    private boolean oncePerMember(MktActivity a) {
        JsonNode rule = activityService.parse(a.getRuleJson());
        if (rule.has("oncePerMember")) return rule.get("oncePerMember").asBoolean(true);
        return !PAY_REWARD_TYPES.contains(a.getActivityType());
    }

    private boolean conditionMet(MktActivity a, MarketingApiDtos.DispatchReq req) {
        JsonNode rule = activityService.parse(a.getRuleJson());
        String type = a.getActivityType();
        BigDecimal amount = req.getAmount() == null ? BigDecimal.ZERO : req.getAmount();
        if ("ORDER_FULL_AMOUNT_REWARD".equals(type)) {
            BigDecimal threshold = dec(rule, "thresholdAmount");
            return amount.compareTo(threshold) >= 0;
        }
        if ("ORDER_FULL_TIMES_REWARD".equals(type)) {
            int times = rule.path("times").asInt(0);
            return req.getOrderTimes() != null && req.getOrderTimes() >= times;
        }
        return true;
    }

    private boolean alreadyAwarded(Long tenantId, Long memberId, Long activityId) {
        Integer c = rewardRecordMapper.selectCount(new LambdaQueryWrapper<MktRewardRecord>()
                .eq(MktRewardRecord::getTenantId, tenantId)
                .eq(MktRewardRecord::getMemberId, memberId)
                .eq(MktRewardRecord::getActivityId, activityId)
                .eq(MktRewardRecord::getStatus, "SUCCESS"));
        return c != null && c > 0;
    }

    private MktRewardRecord findRecord(Long tenantId, Long memberId, Long activityId, String bizKey) {
        List<MktRewardRecord> rows = rewardRecordMapper.selectList(new LambdaQueryWrapper<MktRewardRecord>()
                .eq(MktRewardRecord::getTenantId, tenantId)
                .eq(MktRewardRecord::getMemberId, memberId)
                .eq(MktRewardRecord::getActivityId, activityId)
                .eq(MktRewardRecord::getBizKey, bizKey));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private MarketingApiDtos.AppliedReward executeReward(MktActivity a, MarketingApiDtos.DispatchReq req, String bizType) {
        JsonNode rule = activityService.parse(a.getRuleJson());
        List<PlanReward> plans = planOf(a, rule, req);
        String rewardsJson = plansToJson(plans, req.getAmount());

        MktRewardRecord rec = new MktRewardRecord();
        rec.setTenantId(req.getTenantId());
        rec.setMemberId(req.getMemberId());
        rec.setActivityId(a.getId());
        rec.setBizKey(req.getBizKey());
        rec.setBizType(bizType);
        rec.setRewardsJson(rewardsJson);
        rec.setStatus("SUCCESS");
        rec.setFailReason("");
        rec.setCreatedAt(LocalDateTime.now());
        rec.setUpdatedAt(LocalDateTime.now());
        rewardRecordMapper.insert(rec);

        MarketingApiDtos.AppliedReward applied = new MarketingApiDtos.AppliedReward();
        applied.setActivityId(a.getId());
        applied.setPoints(0);
        applied.setGrowth(0);
        List<String> errors = issuePlans(a, req.getTenantId(), req.getMemberId(), req.getBizKey(), plans, applied);
        if (!errors.isEmpty()) {
            rec.setStatus("FAILED");
            rec.setFailReason(truncate(String.join("; ", errors), 120));
            rec.setUpdatedAt(LocalDateTime.now());
            rewardRecordMapper.updateById(rec);
            applied.setStatus("FAILED");
            applied.setReason(rec.getFailReason());
        } else {
            applied.setStatus("SUCCESS");
        }
        return applied;
    }

    private List<PlanReward> planOf(MktActivity a, JsonNode rule, MarketingApiDtos.DispatchReq req) {
        List<PlanReward> plans = new ArrayList<>();
        if ("ORDER_REWARD".equals(a.getActivityType())) {
            BigDecimal amount = req.getAmount() == null ? BigDecimal.ZERO : req.getAmount();
            BigDecimal pPerYuan = rule.has("pointsPerYuan") ? rule.get("pointsPerYuan").decimalValue() : BigDecimal.ONE;
            BigDecimal gPerYuan = rule.has("growthPerYuan") ? rule.get("growthPerYuan").decimalValue() : BigDecimal.ONE;
            int points = amount.multiply(pPerYuan).setScale(0, RoundingMode.FLOOR).intValue();
            int growth = amount.multiply(gPerYuan).setScale(0, RoundingMode.FLOOR).intValue();
            if (points > 0) plans.add(PlanReward.point(points));
            if (growth > 0) plans.add(PlanReward.growth(growth));
            return plans;
        }
        if (rule.has("rewards") && rule.get("rewards").isArray()) {
            for (JsonNode rw : rule.get("rewards")) {
                String type = rw.path("type").asText("");
                if ("COUPON".equals(type)) {
                    plans.add(PlanReward.coupon(rw.path("activityId").asLong(0), rw.path("qty").asInt(1)));
                } else if ("POINT".equals(type)) {
                    plans.add(PlanReward.point(rw.path("points").asInt(0)));
                } else if ("GROWTH".equals(type)) {
                    plans.add(PlanReward.growth(rw.path("growth").asInt(0)));
                }
            }
        }
        return plans;
    }

    private List<String> issuePlans(MktActivity a, Long tenantId, Long memberId, String bizKey,
                                    List<PlanReward> plans, MarketingApiDtos.AppliedReward applied) {
        List<String> errors = new ArrayList<>();
        int idx = 0;
        for (PlanReward p : plans) {
            idx++;
            try {
                if ("COUPON".equals(p.type)) {
                    List<MarketingApiDtos.GrantResp> grants = couponService.grantQty(
                            tenantId, p.activityId, memberId, "REWARD",
                            bizKey + "-A" + a.getId() + "-" + idx, 0L, p.value);
                    applied.getCoupons().addAll(grants);
                } else if ("POINT".equals(p.type) && p.value > 0) {
                    MemberApiDtos.PointsReq req = new MemberApiDtos.PointsReq();
                    req.setTenantId(tenantId);
                    req.setMemberId(memberId);
                    req.setPoints(p.value);
                    req.setBizNo(bizKey + "-A" + a.getId() + "-" + idx);
                    req.setRemark("活动奖励:" + a.getName());
                    memberFeignClient.pointsAdd(req);
                    applied.setPoints((applied.getPoints() == null ? 0 : applied.getPoints()) + p.value);
                } else if ("GROWTH".equals(p.type) && p.value > 0) {
                    MemberApiDtos.GrowthReq req = new MemberApiDtos.GrowthReq();
                    req.setTenantId(tenantId);
                    req.setMemberId(memberId);
                    req.setGrowth(p.value);
                    req.setBizNo(bizKey + "-A" + a.getId() + "-" + idx + "-G");
                    memberFeignClient.growthAdd(req);
                    applied.setGrowth((applied.getGrowth() == null ? 0 : applied.getGrowth()) + p.value);
                }
            } catch (Exception e) {
                BizException be = FeignErrorUtil.toBiz(e);
                errors.add(be.getMessage());
            }
        }
        return errors;
    }

    // ===================== 管理端查询/重试 =====================

    public PageResult<MktRewardRecord> pageRecords(UserContext ctx, long pageNum, long pageSize,
                                                   Long memberId, Long activityId, String status) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<MktRewardRecord> qw = new LambdaQueryWrapper<MktRewardRecord>()
                .eq(MktRewardRecord::getTenantId, ctx.getTenantId())
                .orderByDesc(MktRewardRecord::getId);
        // 数据范围（DEF-019）：非 ALL 仅返回范围内会员记录；范围为空或指定范围外 memberId 返回空页
        List<Long> scoped = couponService.scopedMemberIds(ctx, 5000);
        if (scoped != null) {
            if (scoped.isEmpty()) return PageResult.of(0, new ArrayList<>());
            if (memberId != null && !scoped.contains(memberId)) return PageResult.of(0, new ArrayList<>());
            qw.in(MktRewardRecord::getMemberId, scoped);
        }
        if (memberId != null) qw.eq(MktRewardRecord::getMemberId, memberId);
        if (activityId != null) qw.eq(MktRewardRecord::getActivityId, activityId);
        if (StringUtils.hasText(status)) qw.eq(MktRewardRecord::getStatus, status);
        Page<MktRewardRecord> page = rewardRecordMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    public MktRewardRecord retry(UserContext ctx, Long recordId) {
        MktRewardRecord rec = rewardRecordMapper.selectById(recordId);
        if (rec == null || !ctx.getTenantId().equals(rec.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "发奖记录不存在");
        }
        // 数据范围（DEF-019）：非 ALL 不可重试范围外会员的记录
        List<Long> scoped = couponService.scopedMemberIds(ctx, 5000);
        if (scoped != null && (scoped.isEmpty() || !scoped.contains(rec.getMemberId()))) {
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if ("SUCCESS".equals(rec.getStatus())) return rec;
        MktActivity a = activityService.requireActivity(ctx.getTenantId(), rec.getActivityId());
        List<PlanReward> plans = parsePlans(rec.getRewardsJson());
        MarketingApiDtos.AppliedReward applied = new MarketingApiDtos.AppliedReward();
        List<String> errors = issuePlans(a, rec.getTenantId(), rec.getMemberId(), rec.getBizKey(), plans, applied);
        rec.setUpdatedAt(LocalDateTime.now());
        if (errors.isEmpty()) {
            rec.setStatus("SUCCESS");
            rec.setFailReason("");
        } else {
            rec.setStatus("FAILED");
            rec.setFailReason(truncate(String.join("; ", errors), 120));
        }
        rewardRecordMapper.updateById(rec);
        return rec;
    }

    // ===================== 工具 =====================

    private static class PlanReward {
        String type;
        long activityId;
        int value;

        static PlanReward coupon(long activityId, int qty) {
            PlanReward p = new PlanReward();
            p.type = "COUPON";
            p.activityId = activityId;
            p.value = Math.max(qty, 1);
            return p;
        }

        static PlanReward point(int points) {
            PlanReward p = new PlanReward();
            p.type = "POINT";
            p.value = points;
            return p;
        }

        static PlanReward growth(int growth) {
            PlanReward p = new PlanReward();
            p.type = "GROWTH";
            p.value = growth;
            return p;
        }
    }

    private String plansToJson(List<PlanReward> plans, BigDecimal amount) {
        ObjectNode root = MAPPER.createObjectNode();
        if (amount != null) root.put("amount", amount.toPlainString());
        ArrayNode arr = root.putArray("rewards");
        for (PlanReward p : plans) {
            ObjectNode n = arr.addObject();
            n.put("type", p.type);
            if ("COUPON".equals(p.type)) {
                n.put("activityId", p.activityId);
                n.put("qty", p.value);
            } else {
                n.put(p.type.equals("POINT") ? "points" : "growth", p.value);
            }
        }
        return root.toString();
    }

    private List<PlanReward> parsePlans(String json) {
        List<PlanReward> plans = new ArrayList<>();
        if (!StringUtils.hasText(json)) return plans;
        try {
            JsonNode root = MAPPER.readTree(json);
            JsonNode arr = root.get("rewards");
            if (arr == null || !arr.isArray()) return plans;
            for (JsonNode n : arr) {
                String type = n.path("type").asText("");
                if ("COUPON".equals(type)) plans.add(PlanReward.coupon(n.path("activityId").asLong(0), n.path("qty").asInt(1)));
                else if ("POINT".equals(type)) plans.add(PlanReward.point(n.path("points").asInt(0)));
                else if ("GROWTH".equals(type)) plans.add(PlanReward.growth(n.path("growth").asInt(0)));
            }
        } catch (Exception e) {
            log.warn("parse rewardsJson failed: {}", json);
        }
        return plans;
    }

    private BigDecimal dec(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) return BigDecimal.ZERO;
        try {
            return node.get(field).isNumber() ? node.get(field).decimalValue() : new BigDecimal(node.get(field).asText().trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
