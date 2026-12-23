package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.marketing.dto.OtherDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.entity.MktPointsExchange;
import com.restaurant.saas.marketing.entity.MktRewardRecord;
import com.restaurant.saas.marketing.mapper.MktActivityMapper;
import com.restaurant.saas.marketing.mapper.MktCouponInstanceMapper;
import com.restaurant.saas.marketing.mapper.MktPointsExchangeMapper;
import com.restaurant.saas.marketing.mapper.MktRewardRecordMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 活动效果统计（P1 简化版：券发放/核销、发奖成功/失败、兑换次数）；报表与列表均按操作人数据范围收敛（DEF-018）。 */
@Service
public class StatsService {

    private final ActivityService activityService;
    private final CouponService couponService;
    private final MktActivityMapper activityMapper;
    private final MktCouponInstanceMapper instanceMapper;
    private final MktRewardRecordMapper rewardMapper;
    private final MktPointsExchangeMapper exchangeMapper;

    public StatsService(ActivityService activityService, CouponService couponService,
                        MktActivityMapper activityMapper, MktCouponInstanceMapper instanceMapper,
                        MktRewardRecordMapper rewardMapper, MktPointsExchangeMapper exchangeMapper) {
        this.activityService = activityService;
        this.couponService = couponService;
        this.activityMapper = activityMapper;
        this.instanceMapper = instanceMapper;
        this.rewardMapper = rewardMapper;
        this.exchangeMapper = exchangeMapper;
    }

    public List<OtherDtos.ActivityStatsVO> stats(UserContext ctx, Long activityId) {
        List<MktActivity> acts;
        if (activityId != null) {
            // 指定活动需在当前操作人数据范围内：不存在 40401、越权 40301
            acts = Collections.singletonList(activityService.requireAccessible(ctx, activityId));
        } else {
            LambdaQueryWrapper<MktActivity> qw = new LambdaQueryWrapper<MktActivity>()
                    .eq(MktActivity::getTenantId, ctx.getTenantId());
            if (!activityService.applyListDataScope(ctx, qw)) return new ArrayList<>();
            qw.orderByDesc(MktActivity::getId).last("LIMIT 100");
            acts = activityMapper.selectList(qw);
        }
        // 涉及会员的统计同样按操作人数据范围过滤（ALL 不限；范围为空直接全 0）
        List<Long> scopedMemberIds = couponService.scopedMemberIds(ctx, 5000);
        boolean emptyScope = scopedMemberIds != null && scopedMemberIds.isEmpty();
        List<OtherDtos.ActivityStatsVO> list = new ArrayList<>();
        for (MktActivity a : acts) {
            OtherDtos.ActivityStatsVO vo = new OtherDtos.ActivityStatsVO();
            vo.setActivityId(a.getId());
            vo.setName(a.getName());
            vo.setActivityType(a.getActivityType());
            vo.setStatus(a.getStatus());
            vo.setQuotaTotal(a.getQuotaTotal() == null ? 0 : a.getQuotaTotal());
            vo.setQuotaUsed(a.getQuotaUsed() == null ? 0 : a.getQuotaUsed());
            int granted = 0, used = 0, rewardSuccess = 0, rewardFailed = 0, exchangeCount = 0;
            if (!emptyScope) {
                granted = count(instanceMapper.selectCount(withMemberScope(new LambdaQueryWrapper<MktCouponInstance>()
                        .eq(MktCouponInstance::getTenantId, ctx.getTenantId())
                        .eq(MktCouponInstance::getActivityId, a.getId()), MktCouponInstance::getMemberId, scopedMemberIds)));
                used = count(instanceMapper.selectCount(withMemberScope(new LambdaQueryWrapper<MktCouponInstance>()
                        .eq(MktCouponInstance::getTenantId, ctx.getTenantId())
                        .eq(MktCouponInstance::getActivityId, a.getId())
                        .eq(MktCouponInstance::getStatus, "USED"), MktCouponInstance::getMemberId, scopedMemberIds)));
                rewardSuccess = count(rewardMapper.selectCount(withMemberScope(new LambdaQueryWrapper<MktRewardRecord>()
                        .eq(MktRewardRecord::getTenantId, ctx.getTenantId())
                        .eq(MktRewardRecord::getActivityId, a.getId())
                        .eq(MktRewardRecord::getStatus, "SUCCESS"), MktRewardRecord::getMemberId, scopedMemberIds)));
                rewardFailed = count(rewardMapper.selectCount(withMemberScope(new LambdaQueryWrapper<MktRewardRecord>()
                        .eq(MktRewardRecord::getTenantId, ctx.getTenantId())
                        .eq(MktRewardRecord::getActivityId, a.getId())
                        .eq(MktRewardRecord::getStatus, "FAILED"), MktRewardRecord::getMemberId, scopedMemberIds)));
                exchangeCount = count(exchangeMapper.selectCount(withMemberScope(new LambdaQueryWrapper<MktPointsExchange>()
                        .eq(MktPointsExchange::getTenantId, ctx.getTenantId())
                        .eq(MktPointsExchange::getActivityId, a.getId()), MktPointsExchange::getMemberId, scopedMemberIds)));
            }
            vo.setCouponGranted(granted);
            vo.setCouponUsed(used);
            vo.setRewardSuccess(rewardSuccess);
            vo.setRewardFailed(rewardFailed);
            vo.setExchangeCount(exchangeCount);
            list.add(vo);
        }
        return list;
    }

    /** scopedMemberIds 为 null 表示 ALL 不限；否则追加 member_id IN 条件。 */
    private <T> LambdaQueryWrapper<T> withMemberScope(LambdaQueryWrapper<T> qw,
                                                      com.baomidou.mybatisplus.core.toolkit.support.SFunction<T, ?> memberColumn,
                                                      List<Long> scopedMemberIds) {
        if (scopedMemberIds != null) qw.in(memberColumn, scopedMemberIds);
        return qw;
    }

    private int count(Integer c) {
        return c == null ? 0 : c;
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");

    /**
     * 券与积分报表：券状态分布/核销率/转赠次数、发放渠道分布、近 7 日发放与核销趋势，
     * 以及发奖记录积分/成长发放（按事件类型）、积分商城兑换次数与消耗。
     * TODO M3：数据量大后迁移到 SQL 聚合或离线报表，当前为租户内明细拉取后内存汇总（与演示规模匹配）。
     */
    public OtherDtos.CouponPointsReportVO couponPointsReport(UserContext ctx) {
        Long tenantId = ctx.getTenantId();
        OtherDtos.CouponPointsReportVO vo = new OtherDtos.CouponPointsReportVO();
        // 数据范围：STORE/CUSTOM 仅本店会员、BRAND 仅本品牌会员、ALL 不限（DEF-018）；范围为空直接零值报表
        List<Long> scopedMemberIds = couponService.scopedMemberIds(ctx, 5000);
        boolean emptyScope = scopedMemberIds != null && scopedMemberIds.isEmpty();

        // ===== 券 =====
        List<MktCouponInstance> instances = emptyScope ? Collections.emptyList()
                : instanceMapper.selectList(withMemberScope(new LambdaQueryWrapper<MktCouponInstance>()
                        .eq(MktCouponInstance::getTenantId, tenantId), MktCouponInstance::getMemberId, scopedMemberIds));
        OtherDtos.CouponSummary cs = new OtherDtos.CouponSummary();
        Map<String, Integer> grantCounts = new LinkedHashMap<>();
        LocalDate today = LocalDate.now();
        LocalDate start = today.minusDays(6);
        Map<LocalDate, int[]> trendMap = new LinkedHashMap<>();
        for (int i = 0; i < 7; i++) trendMap.put(start.plusDays(i), new int[]{0, 0});
        int unused = 0, locked = 0, used = 0, expired = 0, transfers = 0;
        for (MktCouponInstance inst : instances) {
            String st = inst.getStatus() == null ? "" : inst.getStatus();
            switch (st) {
                case "UNUSED": unused++; break;
                case "LOCKED": locked++; break;
                case "USED": used++; break;
                case "EXPIRED": expired++; break;
                default: break;
            }
            String gt = inst.getGrantType() == null || inst.getGrantType().trim().isEmpty() ? "MANUAL" : inst.getGrantType().trim();
            grantCounts.merge(gt, 1, Integer::sum);
            if (inst.getTransferCount() != null) transfers += inst.getTransferCount();
            addTrend(trendMap, inst.getCreatedAt(), 0);
            addTrend(trendMap, inst.getUsedTime(), 1);
        }
        cs.setTotal(instances.size());
        cs.setUnused(unused);
        cs.setLocked(locked);
        cs.setUsed(used);
        cs.setExpired(expired);
        cs.setTransfers(transfers);
        cs.setUsedRate(instances.isEmpty() ? 0.0
                : BigDecimal.valueOf(used * 100.0 / instances.size()).setScale(1, RoundingMode.HALF_UP).doubleValue());
        vo.setCoupon(cs);

        List<OtherDtos.CouponTrendPoint> trend = new ArrayList<>();
        for (Map.Entry<LocalDate, int[]> e : trendMap.entrySet()) {
            OtherDtos.CouponTrendPoint p = new OtherDtos.CouponTrendPoint();
            p.setDate(e.getKey().format(DAY_FMT));
            p.setGranted(e.getValue()[0]);
            p.setUsed(e.getValue()[1]);
            trend.add(p);
        }
        vo.setCouponTrend(trend);

        List<OtherDtos.NameCount> grantTypes = new ArrayList<>();
        for (Map.Entry<String, Integer> e : grantCounts.entrySet()) {
            grantTypes.add(new OtherDtos.NameCount(e.getKey(), e.getValue()));
        }
        grantTypes.sort(Comparator.comparingInt(OtherDtos.NameCount::getCount).reversed()
                .thenComparing(OtherDtos.NameCount::getName));
        vo.setGrantTypes(grantTypes);

        // ===== 积分 / 发奖 =====
        List<MktRewardRecord> records = emptyScope ? Collections.emptyList()
                : rewardMapper.selectList(withMemberScope(new LambdaQueryWrapper<MktRewardRecord>()
                        .eq(MktRewardRecord::getTenantId, tenantId), MktRewardRecord::getMemberId, scopedMemberIds));
        OtherDtos.PointsSummary ps = new OtherDtos.PointsSummary();
        int rewardSuccess = 0, rewardFailed = 0;
        long pointsIssued = 0, growthIssued = 0;
        Map<String, OtherDtos.BizPointsRow> byBiz = new LinkedHashMap<>();
        for (MktRewardRecord rec : records) {
            boolean ok = "SUCCESS".equals(rec.getStatus());
            if (ok) rewardSuccess++;
            else if ("FAILED".equals(rec.getStatus())) rewardFailed++;
            if (!ok) continue;
            long pts = 0, grw = 0;
            // rewards_json 结构：{"amount":"...","rewards":[{"type":"POINT","points":50},{"type":"COUPON",...}]}
            String json = rec.getRewardsJson();
            if (json != null && !json.trim().isEmpty()) {
                try {
                    JsonNode arr = MAPPER.readTree(json).get("rewards");
                    if (arr != null && arr.isArray()) {
                        for (JsonNode n : arr) {
                            String type = n.path("type").asText("");
                            if ("POINT".equals(type)) pts += n.path("points").asLong(0);
                            else if ("GROWTH".equals(type)) grw += n.path("growth").asLong(0);
                        }
                    }
                } catch (Exception ignore) {
                    // 历史/坏数据跳过，不阻断报表
                }
            }
            pointsIssued += pts;
            growthIssued += grw;
            String bizType = rec.getBizType() == null || rec.getBizType().trim().isEmpty() ? "UNKNOWN" : rec.getBizType().trim();
            OtherDtos.BizPointsRow row = byBiz.get(bizType);
            if (row == null) {
                row = new OtherDtos.BizPointsRow();
                row.setBizType(bizType);
                byBiz.put(bizType, row);
            }
            row.setRecords(row.getRecords() + 1);
            row.setPoints(row.getPoints() + pts);
            row.setGrowth(row.getGrowth() + grw);
        }
        ps.setRewardSuccessCount(rewardSuccess);
        ps.setRewardFailedCount(rewardFailed);
        ps.setRewardPointsIssued(pointsIssued);
        ps.setRewardGrowthIssued(growthIssued);

        List<MktPointsExchange> exchanges = emptyScope ? Collections.emptyList()
                : exchangeMapper.selectList(withMemberScope(new LambdaQueryWrapper<MktPointsExchange>()
                        .eq(MktPointsExchange::getTenantId, tenantId), MktPointsExchange::getMemberId, scopedMemberIds));
        int exCount = 0;
        long exPoints = 0;
        BigDecimal exCash = BigDecimal.ZERO;
        for (MktPointsExchange ex : exchanges) {
            String st = ex.getStatus() == null ? "" : ex.getStatus();
            if (!st.isEmpty() && !"SUCCESS".equals(st)) continue;
            exCount++;
            if (ex.getPointsCost() != null) exPoints += ex.getPointsCost();
            if (ex.getCashCost() != null) exCash = exCash.add(ex.getCashCost());
        }
        ps.setExchangeCount(exCount);
        ps.setExchangePointsCost(exPoints);
        ps.setExchangeCashCost(exCash.setScale(2, RoundingMode.HALF_UP));
        vo.setPoints(ps);

        List<OtherDtos.BizPointsRow> bizRows = new ArrayList<>(byBiz.values());
        bizRows.sort(Comparator.comparingLong(OtherDtos.BizPointsRow::getPoints).reversed()
                .thenComparing(OtherDtos.BizPointsRow::getBizType));
        vo.setPointsByBiz(bizRows);
        return vo;
    }

    private void addTrend(Map<LocalDate, int[]> trendMap, LocalDateTime time, int idx) {
        if (time == null) return;
        LocalDate d = time.toLocalDate();
        int[] c = trendMap.get(d);
        if (c != null) c[idx]++;
    }
}
