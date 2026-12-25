package com.restaurant.saas.insight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.insight.dto.InsightDtos;
import com.restaurant.saas.insight.entity.InsightActionExecution;
import com.restaurant.saas.insight.entity.InsightAgentRun;
import com.restaurant.saas.insight.mapper.InsightActionExecutionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 经营参谋「分析 → 执行 → 复盘」闭环服务：
 * <ol>
 *   <li><b>一键转交执行</b>：人工确认（confirmed=true）后，把分析报告中的 executable 建议（marketingGoal）转交营销 Agent 执行；</li>
 *   <li><b>幂等防重</b>：同一条 run + actionCode 由数据库唯一约束保证只执行一次；在途重复提交返回 40909，已完成的重复点击直接回放结果；</li>
 *   <li><b>权限与范围护栏</b>：要求 insight:ai:use（入口）+ marketing:ai:use，且营销 Agent 以确认人的数据范围执行（分析范围 = 执行范围）；</li>
 *   <li><b>效果复盘</b>：执行日 + N 天后按同一数据范围回看执行日起至今的券发放/核销，与等长上一周期基线对比并给出规则结论。</li>
 * </ol>
 * 仅依赖服务端数据与规则阈值，不调用大模型；执行失败也落库留痕（FAILED + errorMsg）供用户查看。
 */
@Service
public class InsightActionExecutionService {

    private static final Logger log = LoggerFactory.getLogger(InsightActionExecutionService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String STATUS_RUNNING = "RUNNING";
    private static final String STATUS_SUCCESS = "SUCCESS";
    private static final String STATUS_FAILED = "FAILED";

    private final InsightActionExecutionMapper execMapper;
    private final InsightAgentRunService runLogService;
    private final MarketingFeignClient marketingFeignClient;
    private final InsightProperties props;

    public InsightActionExecutionService(InsightActionExecutionMapper execMapper, InsightAgentRunService runLogService,
                                         MarketingFeignClient marketingFeignClient, InsightProperties props) {
        this.execMapper = execMapper;
        this.runLogService = runLogService;
        this.marketingFeignClient = marketingFeignClient;
        this.props = props;
    }

    // ===================== 一键执行 =====================

    public InsightDtos.ActionExecutionVO execute(UserContext ctx, InsightDtos.ActionExecuteReq req) {
        if (ctx == null || ctx.getTenantId() == null || ctx.getUserId() == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "未登录");
        }
        if (req == null || req.getRunId() == null || !StringUtils.hasText(req.getActionCode())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "runId 与 actionCode 必填");
        }
        if (!Boolean.TRUE.equals(req.getConfirmed())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请先人工确认执行内容（confirmed=true）");
        }
        InsightAgentRun run = runLogService.requireRun(ctx, req.getRunId());
        String actionCode = req.getActionCode().trim();
        InsightDtos.ActionVO action = findAction(runLogService.reportOf(run), actionCode);
        if (action == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该分析结果中不存在建议: " + actionCode);
        }
        if (!action.isExecutable() || !StringUtils.hasText(action.getMarketingGoal())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该建议暂不支持自动执行，请按建议手工处理");
        }
        requireMarketingPermission(ctx);

        // 幂等：同一建议已有记录时，在途 → 40909；已结束 → 回放结果，不重复调用营销 Agent
        InsightActionExecution existing = findExisting(ctx.getTenantId(), run.getId(), actionCode);
        if (existing != null) return replay(existing);

        InsightActionExecution ex = new InsightActionExecution();
        ex.setTenantId(ctx.getTenantId());
        ex.setUserId(ctx.getUserId());
        ex.setRunId(run.getId());
        ex.setActionCode(actionCode);
        ex.setActionTitle(trunc(action.getTitle(), 160));
        ex.setMarketingGoal(trunc(action.getMarketingGoal(), 600));
        ex.setExecDataScope(normalizeScope(ctx.getDataScope()));
        ex.setExecBrandId(ctx.getBrandId());
        ex.setExecStoreIds(joinIds(ctx.getStoreIds()));
        ex.setStatus(STATUS_RUNNING);
        ex.setSuccess(0);
        ex.setReply("");
        ex.setErrorMsg("");
        ex.setMarketingRuntimeRunId("");
        ex.setMarketingSource("");
        ex.setMarketingSourceLabel("");
        ex.setMarketingTokensUsed(0);
        ex.setMarketingStepCount(0);
        ex.setFallbackReason("");
        ex.setActivityIdsJson("[]");
        ex.setElapsedMs(0L);
        ex.setReviewStatus("PENDING");
        LocalDateTime now = LocalDateTime.now();
        ex.setCreatedAt(now);
        ex.setUpdatedAt(now);
        try {
            execMapper.insert(ex);
        } catch (DuplicateKeyException e) {
            InsightActionExecution dup = findExisting(ctx.getTenantId(), run.getId(), actionCode);
            if (dup == null) throw new BizException(ErrorCode.SERVICE_BUSY, "执行记录写入冲突，请稍后重试");
            return replay(dup);
        }

        // 转交营销 Agent 执行（内部接口，携带确认人的数据范围；幂等键绑定本次执行记录 ID）
        long t0 = System.currentTimeMillis();
        try {
            MarketingApiDtos.AgentRunInternalReq call = new MarketingApiDtos.AgentRunInternalReq();
            call.setTenantId(ctx.getTenantId());
            call.setUserId(ctx.getUserId());
            call.setUsername(ctx.getUsername() == null ? "insight" : ctx.getUsername());
            call.setDataScope(ex.getExecDataScope());
            call.setBrandId(ctx.getBrandId());
            call.setStoreIds(ctx.getStoreIds() == null ? new ArrayList<>() : new ArrayList<>(ctx.getStoreIds()));
            call.setGoal(action.getMarketingGoal());
            call.setIdempotencyKey("insight-exec-" + ex.getId());
            MarketingApiDtos.AgentRunInternalResp resp = marketingFeignClient.insightAgentRun(call);
            applyMarketingResult(ex, resp);
        } catch (Exception e) {
            String msg = brief(e);
            ex.setStatus(STATUS_FAILED);
            ex.setSuccess(0);
            ex.setErrorMsg(trunc("营销 Agent 调用失败：" + msg, 500));
            ex.setReply(trunc("执行失败：" + msg + "。请稍后重试，或重新发起一次分析后再执行。", 2000));
            log.warn("[经营参谋] 建议执行失败 tenantId={} runId={} action={}: {}", ctx.getTenantId(), run.getId(), actionCode, msg);
        }
        ex.setElapsedMs(System.currentTimeMillis() - t0);
        ex.setUpdatedAt(LocalDateTime.now());
        try {
            execMapper.updateById(ex);
        } catch (Exception e) {
            log.warn("[经营参谋] 执行记录更新失败（不影响本次返回）: {}", e.getMessage());
        }
        return toVO(ex, false);
    }

    private void applyMarketingResult(InsightActionExecution ex, MarketingApiDtos.AgentRunInternalResp resp) {
        if (resp == null) {
            ex.setStatus(STATUS_FAILED);
            ex.setSuccess(0);
            ex.setErrorMsg("营销 Agent 未返回结果");
            ex.setReply("执行失败：营销 Agent 未返回结果，请稍后重试。");
            return;
        }
        boolean ok = resp.isSuccess();
        ex.setStatus(ok ? STATUS_SUCCESS : STATUS_FAILED);
        ex.setSuccess(ok ? 1 : 0);
        ex.setReply(trunc(resp.getReply(), 2000));
        ex.setErrorMsg(ok ? "" : trunc("营销 Agent 未完成目标：" + (resp.getReply() == null ? "" : resp.getReply()), 500));
        ex.setMarketingRunId(resp.getRunId());
        ex.setMarketingRuntimeRunId(trunc(resp.getRuntimeRunId(), 64));
        ex.setMarketingSource(trunc(resp.getSource(), 32));
        ex.setMarketingSourceLabel(trunc(resp.getSourceLabel(), 160));
        ex.setMarketingTokensUsed(resp.getTokensUsed() == null ? 0 : resp.getTokensUsed());
        ex.setMarketingStepCount(resp.getStepCount());
        ex.setFallbackReason(trunc(resp.getFallbackReason(), 64));
        ex.setActivityIdsJson(toIdsJson(resp.getActivityIds()));
        ex.setSegmentId(resp.getSegmentId());
        ex.setSegmentCount(resp.getSegmentCount());
        ex.setCampaignTotal(resp.getCampaignTotal());
        ex.setCampaignSent(resp.getCampaignSent());
        ex.setCampaignSkipped(resp.getCampaignSkipped());
        ex.setCampaignFailed(resp.getCampaignFailed());
    }

    private InsightDtos.ActionExecutionVO replay(InsightActionExecution existing) {
        if (STATUS_RUNNING.equals(existing.getStatus())) {
            throw new BizException(ErrorCode.IDEMPOTENT_PROCESSING, "该建议正在执行中，请勿重复提交");
        }
        return toVO(existing, true);
    }

    private InsightDtos.ActionVO findAction(InsightDtos.ReportVO report, String code) {
        if (report == null || report.getActions() == null) return null;
        for (InsightDtos.ActionVO a : report.getActions()) {
            if (a != null && code.equals(a.getCode())) return a;
        }
        return null;
    }

    private void requireMarketingPermission(UserContext ctx) {
        List<String> perms = ctx.getPermissions();
        boolean ok = perms != null && (perms.contains("*") || perms.contains("marketing:ai:use"));
        if (!ok) {
            throw new BizException(ErrorCode.FORBIDDEN, "缺少营销 Agent 执行权限（marketing:ai:use），无法转交执行");
        }
    }

    private InsightActionExecution findExisting(Long tenantId, Long runId, String actionCode) {
        return execMapper.selectOne(new LambdaQueryWrapper<InsightActionExecution>()
                .eq(InsightActionExecution::getTenantId, tenantId)
                .eq(InsightActionExecution::getRunId, runId)
                .eq(InsightActionExecution::getActionCode, actionCode)
                .last("LIMIT 1"));
    }

    // ===================== 查询 =====================

    public List<InsightDtos.ActionExecutionVO> listByRun(UserContext ctx, Long runId) {
        InsightAgentRun run = runLogService.requireRun(ctx, runId);
        List<InsightActionExecution> rows = execMapper.selectList(new LambdaQueryWrapper<InsightActionExecution>()
                .eq(InsightActionExecution::getTenantId, ctx.getTenantId())
                .eq(InsightActionExecution::getRunId, run.getId())
                .orderByDesc(InsightActionExecution::getId));
        List<InsightDtos.ActionExecutionVO> out = new ArrayList<>();
        for (InsightActionExecution r : rows) out.add(toVO(r, false));
        return out;
    }

    public PageResult<InsightDtos.ActionExecutionVO> page(UserContext ctx, long pageNum, long pageSize) {
        long size = Math.min(Math.max(pageSize, 1), 50);
        long current = Math.max(pageNum, 1);
        LambdaQueryWrapper<InsightActionExecution> qw = new LambdaQueryWrapper<InsightActionExecution>()
                .eq(InsightActionExecution::getTenantId, ctx.getTenantId());
        if (!"ALL".equals(ctx.getDataScope())) {
            if (ctx.getUserId() == null) return PageResult.of(0, new ArrayList<>());
            qw.eq(InsightActionExecution::getUserId, ctx.getUserId());
        }
        qw.orderByDesc(InsightActionExecution::getId);
        Page<InsightActionExecution> page = execMapper.selectPage(new Page<>(current, size), qw);
        List<InsightDtos.ActionExecutionVO> list = new ArrayList<>();
        for (InsightActionExecution r : page.getRecords()) list.add(toVO(r, false));
        return PageResult.of(page.getTotal(), list);
    }

    public InsightDtos.ActionExecutionVO detail(UserContext ctx, Long id) {
        return toVO(requireOwned(ctx, id), false);
    }

    private InsightActionExecution requireOwned(UserContext ctx, Long id) {
        if (id == null) throw new BizException(ErrorCode.BAD_REQUEST, "id 必填");
        InsightActionExecution ex = execMapper.selectOne(new LambdaQueryWrapper<InsightActionExecution>()
                .eq(InsightActionExecution::getId, id)
                .eq(InsightActionExecution::getTenantId, ctx.getTenantId())
                .last("LIMIT 1"));
        if (ex == null) throw new BizException(ErrorCode.NOT_FOUND, "执行记录不存在: " + id);
        if (!"ALL".equals(ctx.getDataScope())
                && (ctx.getUserId() == null || !ctx.getUserId().equals(ex.getUserId()))) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看该执行记录");
        }
        return ex;
    }

    // ===================== 效果复盘 =====================

    /**
     * 获取执行效果复盘：未到复盘日（执行日 + reviewDays）返回 PENDING；到期后按同一数据范围计算券核销与基线对比，
     * 成功计算后落库缓存，后续直接返回。
     */
    public InsightDtos.ReviewVO review(UserContext ctx, Long id) {
        InsightActionExecution ex = requireOwned(ctx, id);
        if (!STATUS_SUCCESS.equals(ex.getStatus())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "仅成功执行的建议支持效果复盘");
        }
        InsightDtos.ReviewVO cached = parseReview(ex.getReviewJson());
        if (cached != null) return cached;
        InsightDtos.ReviewVO vo = computeReview(ex);
        if (vo == null) {
            // 数据源暂不可用：返回不可用说明，不缓存（下次可重试）
            InsightDtos.ReviewVO na = pendingStub(ex);
            na.setStatus("NO_DATA");
            na.setVerdict("NO_DATA");
            na.setVerdictLabel("数据暂不可用");
            na.setSummary("复盘所需券数据暂不可用，请稍后重试。");
            return na;
        }
        // 仅到期且成功计算的复盘才落库缓存；PENDING 下次继续判定
        if ("DONE".equals(vo.getStatus())) saveReview(ex, vo);
        return vo;
    }

    /** 定时任务调用：对到期且未复盘的执行记录批量计算复盘（每条失败不影响其余）。 */
    public int refreshDueReviews() {
        int reviewDays = Math.max(0, props.getReviewDays());
        LocalDateTime cutoff = LocalDateTime.now().minusDays(reviewDays);
        List<InsightActionExecution> due = execMapper.selectList(new LambdaQueryWrapper<InsightActionExecution>()
                .eq(InsightActionExecution::getStatus, STATUS_SUCCESS)
                .eq(InsightActionExecution::getReviewStatus, "PENDING")
                .le(InsightActionExecution::getCreatedAt, cutoff)
                .orderByAsc(InsightActionExecution::getId)
                .last("LIMIT 50"));
        int done = 0;
        for (InsightActionExecution ex : due) {
            try {
                InsightDtos.ReviewVO vo = computeReview(ex);
                if (vo == null || !"DONE".equals(vo.getStatus())) continue;
                saveReview(ex, vo);
                done++;
                if ("LOW".equals(vo.getVerdict())) {
                    log.info("[经营参谋] 执行复盘未达标 executionId={} runId={} action={}：{}",
                            ex.getId(), ex.getRunId(), ex.getActionCode(), vo.getSummary());
                }
            } catch (Exception e) {
                log.warn("[经营参谋] 执行复盘计算失败 executionId={}: {}", ex.getId(), e.getMessage());
            }
        }
        return done;
    }

    private InsightDtos.ReviewVO computeReview(InsightActionExecution ex) {
        LocalDate execDate = ex.getCreatedAt() == null ? LocalDate.now() : ex.getCreatedAt().toLocalDate();
        LocalDate today = LocalDate.now();
        int reviewDays = Math.max(0, props.getReviewDays());
        InsightDtos.ReviewVO vo = pendingStub(ex);
        vo.setDaysElapsed(Math.max(0, ChronoUnit.DAYS.between(execDate, today)));
        if (today.isBefore(execDate.plusDays(reviewDays))) {
            vo.setStatus("PENDING");
            vo.setVerdict(null);
            vo.setVerdictLabel(null);
            vo.setSummary("执行后第 " + reviewDays + " 天起可复盘，最早复盘日 " + execDate.plusDays(reviewDays) + "（已过 "
                    + vo.getDaysElapsed() + " 天）。");
            return vo;
        }
        try {
            String scope = normalizeScope(ex.getExecDataScope());
            boolean storeScope = "STORE".equals(scope) || "CUSTOM".equals(scope);
            Long brandId = "BRAND".equals(scope) ? ex.getExecBrandId() : null;
            List<Long> storeIds = storeScope ? parseIds(ex.getExecStoreIds()) : null;
            InsightApiDtos.CouponEffect c = marketingFeignClient.insightCouponEffect(ex.getTenantId(),
                    execDate.toString(), today.toString(), scope, brandId, storeIds);
            if (c == null) return null;
            InsightDtos.ReviewVO r = new InsightDtos.ReviewVO();
            r.setStatus("DONE");
            r.setReadyAt(execDate.plusDays(reviewDays).toString());
            r.setDaysElapsed(Math.max(0, ChronoUnit.DAYS.between(execDate, today)));
            r.setFrom(execDate.toString());
            r.setTo(today.toString());
            r.setGranted(c.getGranted());
            r.setUsed(c.getUsed());
            double curPct = InsightFmt.round1(c.getUsedRate() * 100);
            r.setUsedRatePct(curPct);
            double prevPct = 0.0;
            if (c.getPrevious() != null) {
                r.setPrevGranted(c.getPrevious().getGranted());
                r.setPrevUsed(c.getPrevious().getUsed());
                prevPct = InsightFmt.round1(c.getPrevious().getUsedRate() * 100);
                r.setPrevUsedRatePct(prevPct);
            }
            double change = InsightFmt.round1(curPct - prevPct);
            r.setUsedRateChangePct(change);

            InsightProperties.Rules rules = props.getRules();
            double benchmarkPct = rules.getCouponUsedRateMin() * 100;
            if (c.getGranted() < rules.getMinGrantedForCoupon()) {
                r.setVerdict("NO_DATA");
                r.setVerdictLabel("样本不足");
                r.setSummary("执行后至今发放券 " + c.getGranted() + " 张、核销 " + c.getUsed() + " 张（样本少于 "
                        + rules.getMinGrantedForCoupon() + " 张），暂不评估核销率；建议延长观察期或确认召回券已触达到会员。");
            } else if (curPct >= benchmarkPct) {
                r.setVerdict("GOOD");
                r.setVerdictLabel("复盘达标");
                r.setSummary("执行后至今发券 " + c.getGranted() + " 张、核销 " + c.getUsed() + " 张，核销率 "
                        + InsightFmt.pctValue(curPct) + "（基准 " + InsightFmt.pct(rules.getCouponUsedRateMin())
                        + "），较上一等长周期（" + InsightFmt.pctValue(prevPct) + "）变化 " + InsightFmt.signedPt(change)
                        + "；建议沿用当前券门槛，并继续观察复购与回流。");
            } else {
                r.setVerdict("LOW");
                r.setVerdictLabel("复盘待优化");
                r.setSummary("执行后至今发券 " + c.getGranted() + " 张、核销 " + c.getUsed() + " 张，核销率 "
                        + InsightFmt.pctValue(curPct) + " 低于基准 " + InsightFmt.pct(rules.getCouponUsedRateMin())
                        + "（上一等长周期 " + InsightFmt.pctValue(prevPct) + "，变化 " + InsightFmt.signedPt(change)
                        + "）；建议缩短有效期 / 降低使用门槛 / 改为定向触达后再做一轮对比。");
            }
            return r;
        } catch (Exception e) {
            log.warn("[经营参谋] 复盘取数失败 executionId={}: {}", ex.getId(), brief(e));
            return null;
        }
    }

    private InsightDtos.ReviewVO pendingStub(InsightActionExecution ex) {
        LocalDate execDate = ex.getCreatedAt() == null ? LocalDate.now() : ex.getCreatedAt().toLocalDate();
        int reviewDays = Math.max(0, props.getReviewDays());
        InsightDtos.ReviewVO vo = new InsightDtos.ReviewVO();
        vo.setStatus("PENDING");
        vo.setReadyAt(execDate.plusDays(reviewDays).toString());
        vo.setDaysElapsed(Math.max(0, ChronoUnit.DAYS.between(execDate, LocalDate.now())));
        vo.setFrom(execDate.toString());
        vo.setTo(LocalDate.now().toString());
        return vo;
    }

    private void saveReview(InsightActionExecution ex, InsightDtos.ReviewVO vo) {
        try {
            ex.setReviewJson(MAPPER.writeValueAsString(vo));
            ex.setReviewStatus("DONE");
            ex.setReviewedAt(LocalDateTime.now());
            ex.setUpdatedAt(LocalDateTime.now());
            execMapper.updateById(ex);
        } catch (Exception e) {
            log.warn("[经营参谋] 复盘结果落库失败 executionId={}: {}", ex.getId(), e.getMessage());
        }
    }

    // ===================== 转换 =====================

    private InsightDtos.ActionExecutionVO toVO(InsightActionExecution r, boolean alreadyExecuted) {
        InsightDtos.ActionExecutionVO vo = new InsightDtos.ActionExecutionVO();
        vo.setId(r.getId());
        vo.setRunId(r.getRunId());
        vo.setActionCode(r.getActionCode());
        vo.setActionTitle(r.getActionTitle());
        vo.setMarketingGoal(r.getMarketingGoal());
        vo.setStatus(r.getStatus());
        vo.setSuccess(r.getSuccess() != null && r.getSuccess() == 1);
        vo.setAlreadyExecuted(alreadyExecuted);
        vo.setReply(r.getReply());
        vo.setErrorMsg(r.getErrorMsg());
        vo.setMarketingRunId(r.getMarketingRunId());
        vo.setMarketingRuntimeRunId(r.getMarketingRuntimeRunId());
        vo.setMarketingSource(r.getMarketingSource());
        vo.setMarketingSourceLabel(r.getMarketingSourceLabel());
        vo.setMarketingTokensUsed(r.getMarketingTokensUsed() == null ? 0 : r.getMarketingTokensUsed());
        vo.setFallbackReason(r.getFallbackReason());
        vo.setMarketingStepCount(r.getMarketingStepCount() == null ? 0 : r.getMarketingStepCount());
        vo.getActivityIds().addAll(parseIds(r.getActivityIdsJson()));
        vo.setSegmentId(r.getSegmentId());
        vo.setSegmentCount(r.getSegmentCount());
        vo.setCampaignTotal(r.getCampaignTotal());
        vo.setCampaignSent(r.getCampaignSent());
        vo.setCampaignSkipped(r.getCampaignSkipped());
        vo.setCampaignFailed(r.getCampaignFailed());
        vo.setElapsedMs(r.getElapsedMs() == null ? 0L : r.getElapsedMs());
        vo.setCreatedAt(r.getCreatedAt());
        vo.setReviewStatus(r.getReviewStatus() == null ? "PENDING" : r.getReviewStatus());
        if (r.getCreatedAt() != null) {
            vo.setReviewReadyAt(r.getCreatedAt().toLocalDate().plusDays(Math.max(0, props.getReviewDays())).toString());
        }
        vo.setReview(parseReview(r.getReviewJson()));
        return vo;
    }

    private InsightDtos.ReviewVO parseReview(String json) {
        if (!StringUtils.hasText(json)) return null;
        try {
            return MAPPER.readValue(json, InsightDtos.ReviewVO.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String toIdsJson(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return "[]";
        try {
            return MAPPER.writeValueAsString(ids);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static List<Long> parseIds(String raw) {
        List<Long> out = new ArrayList<>();
        if (!StringUtils.hasText(raw)) return out;
        String s = raw.trim();
        if (s.startsWith("[")) {
            try {
                List<Long> parsed = MAPPER.readValue(s, new TypeReference<List<Long>>() {});
                if (parsed != null) out.addAll(parsed);
                return out;
            } catch (Exception ignored) {
                return out;
            }
        }
        for (String part : s.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            try {
                out.add(Long.valueOf(p));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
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

    private static String normalizeScope(String scope) {
        if (!StringUtils.hasText(scope)) return "ALL";
        String s = scope.trim().toUpperCase();
        if ("ALL".equals(s) || "BRAND".equals(s) || "STORE".equals(s) || "CUSTOM".equals(s)) return s;
        return "ALL";
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String brief(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) return t.getClass().getSimpleName();
        msg = msg.replaceAll("\\s+", " ").trim();
        return msg.length() > 160 ? msg.substring(0, 160) + "…" : msg;
    }
}
