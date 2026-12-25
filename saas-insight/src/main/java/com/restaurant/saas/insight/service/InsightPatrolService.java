package com.restaurant.saas.insight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.insight.dto.InsightDtos;
import com.restaurant.saas.insight.entity.InsightPatrolSubscription;
import com.restaurant.saas.insight.mapper.InsightPatrolSubscriptionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 定时自主巡检（主动式经营参谋）：
 * <ul>
 *   <li>用户订阅（insight_patrol_subscription）开启后，调度器每天在配置时间按订阅的数据范围与周期自动运行一次分析；</li>
 *   <li>巡检结果落库 insight_agent_run（trigger_type=SCHEDULED），命中异常则 alerted=1，前端可展示「有异常待处理」；</li>
 *   <li>通过 {@code claimDaily} 原子抢占当天巡检资格，重复调度 / 多实例下同一用户同一天最多巡检一次；</li>
 *   <li>「立即巡检」由用户手动触发（trigger_type=PATROL_MANUAL），可即时体验主动巡检效果。</li>
 * </ul>
 * 巡检只做只读分析与建议生成，不会自动执行发券/建活动（执行仍需人工确认）。
 */
@Service
public class InsightPatrolService {

    private static final Logger log = LoggerFactory.getLogger(InsightPatrolService.class);
    static final List<String> ALLOWED_PERIODS = Arrays.asList(
            InsightPeriod.LAST_7_DAYS, InsightPeriod.LAST_14_DAYS, InsightPeriod.LAST_30_DAYS,
            InsightPeriod.THIS_WEEK, InsightPeriod.LAST_WEEK, InsightPeriod.THIS_MONTH, InsightPeriod.LAST_MONTH);
    private static final String DEFAULT_PERIOD = InsightPeriod.LAST_7_DAYS;

    private final InsightPatrolSubscriptionMapper subMapper;
    private final InsightAgentService agentService;

    @Value("${saas.insight.patrol.schedule-label:每日 08:30}")
    private String scheduleLabel = "每日 08:30";

    public InsightPatrolService(InsightPatrolSubscriptionMapper subMapper, InsightAgentService agentService) {
        this.subMapper = subMapper;
        this.agentService = agentService;
    }

    // ===================== 订阅配置 =====================

    public InsightDtos.PatrolConfigVO getConfig(UserContext ctx) {
        InsightPatrolSubscription row = find(ctx.getTenantId(), ctx.getUserId());
        InsightDtos.PatrolConfigVO vo = new InsightDtos.PatrolConfigVO();
        String periodKey = row == null ? DEFAULT_PERIOD : normalizePeriod(row.getPeriodKey());
        vo.setEnabled(row != null && row.getEnabled() != null && row.getEnabled() == 1);
        vo.setPeriodKey(periodKey);
        vo.setPeriodLabel(InsightPeriod.resolve(periodKey).getLabel());
        vo.setScopeLabel(scopeLabel(ctx));
        if (row != null) {
            vo.setLastPatrolAt(row.getLastPatrolAt());
            vo.setLastRunId(row.getLastRunId());
            vo.setLastAnomalyCount(row.getLastAnomalyCount() == null ? 0 : row.getLastAnomalyCount());
            vo.setHasAlert(vo.getLastAnomalyCount() > 0);
        }
        vo.setSchedule(scheduleLabel);
        return vo;
    }

    public InsightDtos.PatrolConfigVO updateConfig(UserContext ctx, InsightDtos.PatrolConfigReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        InsightPatrolSubscription row = find(ctx.getTenantId(), ctx.getUserId());
        String periodKey;
        if (StringUtils.hasText(req.getPeriodKey())) {
            periodKey = req.getPeriodKey().trim().toLowerCase();
            if (!ALLOWED_PERIODS.contains(periodKey)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "不支持的巡检周期: " + req.getPeriodKey());
            }
        } else {
            periodKey = row == null ? DEFAULT_PERIOD : normalizePeriod(row.getPeriodKey());
        }
        boolean enabled = req.getEnabled() != null ? req.getEnabled()
                : (row != null && row.getEnabled() != null && row.getEnabled() == 1);
        LocalDateTime now = LocalDateTime.now();
        if (row == null) {
            InsightPatrolSubscription s = new InsightPatrolSubscription();
            applyScopeSnapshot(s, ctx);
            s.setPeriodKey(periodKey);
            s.setEnabled(enabled ? 1 : 0);
            s.setLastAnomalyCount(0);
            s.setCreatedAt(now);
            s.setUpdatedAt(now);
            subMapper.insert(s);
        } else {
            applyScopeSnapshot(row, ctx);
            row.setPeriodKey(periodKey);
            row.setEnabled(enabled ? 1 : 0);
            row.setUpdatedAt(now);
            subMapper.updateById(row);
        }
        return getConfig(ctx);
    }

    // ===================== 立即巡检 =====================

    public InsightDtos.AgentRunVO runNow(UserContext ctx, InsightDtos.PatrolRunNowReq req) {
        if (ctx == null || ctx.getTenantId() == null || ctx.getUserId() == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        }
        InsightPatrolSubscription row = find(ctx.getTenantId(), ctx.getUserId());
        String periodKey;
        if (req != null && StringUtils.hasText(req.getPeriodKey())) {
            periodKey = req.getPeriodKey().trim().toLowerCase();
            if (!ALLOWED_PERIODS.contains(periodKey)) {
                throw new BizException(ErrorCode.BAD_REQUEST, "不支持的巡检周期: " + req.getPeriodKey());
            }
        } else {
            periodKey = row == null ? DEFAULT_PERIOD : normalizePeriod(row.getPeriodKey());
        }
        InsightDtos.AgentRunVO vo = agentService.runWithTrigger(ctx, buildRunReq(periodKey, null), "PATROL_MANUAL");
        touch(ctx, row, periodKey, vo, false);
        return vo;
    }

    // ===================== 定时巡检 =====================

    /** 对所有开启巡检的订阅各巡检一次（当天已巡检成功的跳过）；返回本次实际处理数。 */
    public int patrolAll() {
        List<InsightPatrolSubscription> subs = subMapper.selectList(new LambdaQueryWrapper<InsightPatrolSubscription>()
                .eq(InsightPatrolSubscription::getEnabled, 1));
        int processed = 0;
        for (InsightPatrolSubscription sub : subs) {
            try {
                if (patrolOne(sub)) processed++;
            } catch (Exception e) {
                log.warn("[经营参谋] 定时巡检失败 tenantId={} userId={}: {}", sub.getTenantId(), sub.getUserId(), e.getMessage());
            }
        }
        return processed;
    }

    private boolean patrolOne(InsightPatrolSubscription sub) {
        String today = LocalDate.now().toString();
        // 原子抢占：同一订阅同一天只巡检一次（多实例/重复调度安全）
        if (subMapper.claimDaily(sub.getId(), today) != 1) return false;
        String periodKey = normalizePeriod(sub.getPeriodKey());
        UserContext ctx = buildCtx(sub);
        InsightDtos.AgentRunVO vo;
        try {
            vo = agentService.runWithTrigger(ctx, buildRunReq(periodKey, "patrol-" + sub.getTenantId() + "-" + sub.getUserId() + "-" + today), "SCHEDULED");
        } catch (Exception e) {
            // 运行失败释放当天抢占，允许人工/后续补跑
            subMapper.update(null, new LambdaUpdateWrapper<InsightPatrolSubscription>()
                    .eq(InsightPatrolSubscription::getId, sub.getId())
                    .set(InsightPatrolSubscription::getLastPatrolDate, null));
            throw e;
        }
        int anomalies = anomaliesOf(vo);
        LocalDateTime at = LocalDateTime.now();
        InsightPatrolSubscription upd = new InsightPatrolSubscription();
        upd.setId(sub.getId());
        upd.setLastRunId(vo.getRunId());
        upd.setLastAnomalyCount(anomalies);
        upd.setLastPatrolAt(at);
        upd.setUpdatedAt(at);
        subMapper.updateById(upd);
        if (anomalies > 0) {
            log.info("[经营参谋] 定时巡检命中 {} 项异常 tenantId={} userId={} runId={} period={}",
                    anomalies, sub.getTenantId(), sub.getUserId(), vo.getRunId(), periodKey);
        }
        return true;
    }

    // ===================== 内部辅助 =====================

    private void touch(UserContext ctx, InsightPatrolSubscription row, String periodKey, InsightDtos.AgentRunVO vo, boolean touchPatrolDate) {
        LocalDateTime now = LocalDateTime.now();
        int anomalies = anomaliesOf(vo);
        if (row == null) {
            InsightPatrolSubscription s = new InsightPatrolSubscription();
            applyScopeSnapshot(s, ctx);
            s.setPeriodKey(periodKey);
            s.setEnabled(0);
            s.setLastRunId(vo.getRunId());
            s.setLastAnomalyCount(anomalies);
            s.setLastPatrolAt(now);
            s.setCreatedAt(now);
            s.setUpdatedAt(now);
            try {
                subMapper.insert(s);
            } catch (Exception e) {
                log.warn("[经营参谋] 巡检记录写入失败（不影响本次巡检结果）: {}", e.getMessage());
            }
            return;
        }
        InsightPatrolSubscription upd = new InsightPatrolSubscription();
        upd.setId(row.getId());
        upd.setLastRunId(vo.getRunId());
        upd.setLastAnomalyCount(anomalies);
        upd.setLastPatrolAt(now);
        upd.setUpdatedAt(now);
        subMapper.updateById(upd);
    }

    private InsightDtos.AgentRunReq buildRunReq(String periodKey, String idempotencyKey) {
        InsightPeriod p = InsightPeriod.resolve(periodKey);
        InsightDtos.AgentRunReq req = new InsightDtos.AgentRunReq();
        req.setPeriod(periodKey);
        req.setIdempotencyKey(idempotencyKey);
        req.setGoal("自动巡检（" + p.getLabel() + "）：检查营收、订单、客单价、会员复购与沉睡、券核销、商品动销，发现异常请给出建议");
        return req;
    }

    private static int anomaliesOf(InsightDtos.AgentRunVO vo) {
        if (vo == null || vo.getReport() == null || vo.getReport().getAnomalies() == null) return 0;
        return vo.getReport().getAnomalies().size();
    }

    private InsightPatrolSubscription find(Long tenantId, Long userId) {
        if (tenantId == null || userId == null) return null;
        return subMapper.selectOne(new LambdaQueryWrapper<InsightPatrolSubscription>()
                .eq(InsightPatrolSubscription::getTenantId, tenantId)
                .eq(InsightPatrolSubscription::getUserId, userId)
                .last("LIMIT 1"));
    }

    private static void applyScopeSnapshot(InsightPatrolSubscription s, UserContext ctx) {
        s.setTenantId(ctx.getTenantId());
        s.setUserId(ctx.getUserId());
        s.setUsername(ctx.getUsername() == null ? "" : ctx.getUsername());
        s.setDataScope(normalizeScope(ctx.getDataScope()));
        s.setBrandId(ctx.getBrandId());
        s.setStoreIds(joinIds(ctx.getStoreIds()));
    }

    private static UserContext buildCtx(InsightPatrolSubscription sub) {
        UserContext ctx = new UserContext();
        ctx.setTenantId(sub.getTenantId());
        ctx.setUserId(sub.getUserId());
        ctx.setUsername(StringUtils.hasText(sub.getUsername()) ? sub.getUsername() : "patrol");
        ctx.setDataScope(normalizeScope(sub.getDataScope()));
        ctx.setBrandId(sub.getBrandId());
        ctx.setStoreIds(parseIds(sub.getStoreIds()));
        return ctx;
    }

    private static String normalizePeriod(String key) {
        if (!StringUtils.hasText(key)) return DEFAULT_PERIOD;
        String k = key.trim().toLowerCase();
        return ALLOWED_PERIODS.contains(k) ? k : DEFAULT_PERIOD;
    }

    private static String normalizeScope(String scope) {
        if (!StringUtils.hasText(scope)) return "ALL";
        String s = scope.trim().toUpperCase();
        if ("ALL".equals(s) || "BRAND".equals(s) || "STORE".equals(s) || "CUSTOM".equals(s)) return s;
        return "ALL";
    }

    private static String scopeLabel(UserContext ctx) {
        String scope = normalizeScope(ctx.getDataScope());
        if ("ALL".equals(scope)) return "全部门店";
        if ("BRAND".equals(scope)) return "品牌#" + (ctx.getBrandId() == null ? "-" : ctx.getBrandId());
        List<Long> ids = ctx.getStoreIds();
        return ids == null || ids.isEmpty() ? "门店：未绑定门店" : "门店 " + ids;
    }

    private static String joinIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (id == null) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(id);
        }
        return sb.toString();
    }

    private static List<Long> parseIds(String raw) {
        List<Long> out = new ArrayList<>();
        if (!StringUtils.hasText(raw)) return out;
        for (String part : raw.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            try {
                out.add(Long.valueOf(p));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }
}
