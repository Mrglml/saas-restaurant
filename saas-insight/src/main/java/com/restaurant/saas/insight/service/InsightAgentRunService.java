package com.restaurant.saas.insight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.insight.dto.InsightDtos;
import com.restaurant.saas.insight.entity.InsightAgentRun;
import com.restaurant.saas.insight.mapper.InsightAgentRunMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 经营参谋执行记录（insight_agent_run）：保存目标/周期/来源/结论/步数/耗时/结构化报告/轨迹 JSON，
 * 提供按租户分页历史与详情。落库失败只记日志，绝不影响本次分析结果返回。
 * 数据范围：仅 ALL（全部门店）可看本租户全部记录，其余账号只看本人执行记录。
 */
@Service
public class InsightAgentRunService {

    private static final Logger log = LoggerFactory.getLogger(InsightAgentRunService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_JSON_CHARS = 60000;

    private final InsightAgentRunMapper runMapper;

    public InsightAgentRunService(InsightAgentRunMapper runMapper) {
        this.runMapper = runMapper;
    }

    public Long save(UserContext ctx, InsightDtos.AgentRunVO vo) {
        return save(ctx, vo, "MANUAL");
    }

    public Long save(UserContext ctx, InsightDtos.AgentRunVO vo, String triggerType) {
        if (ctx == null || vo == null) return null;
        try {
            InsightAgentRun r = new InsightAgentRun();
            r.setTenantId(ctx.getTenantId());
            r.setUserId(ctx.getUserId() == null ? 0L : ctx.getUserId());
            r.setGoal(trunc(vo.getGoal(), 600));
            r.setPeriodKey(trunc(vo.getPeriodKey(), 32));
            r.setPeriodLabel(trunc(vo.getPeriodLabel(), 32));
            r.setSource(trunc(vo.getSource(), 32));
            r.setSourceLabel(trunc(vo.getSourceLabel(), 160));
            r.setSuccess(vo.isSuccess() ? 1 : 0);
            r.setReply(trunc(vo.getReply(), 2000));
            r.setStepCount(vo.getSteps() == null ? 0 : vo.getSteps().size());
            r.setTotalElapsedMs(vo.getTotalElapsedMs());
            r.setStepsJson(toJson(vo.getSteps()));
            r.setReportJson(vo.getReport() == null ? null : toJson(vo.getReport()));
            r.setRuntimeRunId(trunc(vo.getRuntimeRunId(), 64));
            r.setTokensUsed(vo.getTokensUsed() == null ? 0 : vo.getTokensUsed());
            r.setFallbackReason(trunc(vo.getFallbackReason(), 64));
            String trigger = StringUtils.hasText(triggerType) ? triggerType.trim().toUpperCase() : "MANUAL";
            r.setTriggerType(trunc(trigger, 16));
            r.setAlerted(vo.getReport() != null && !vo.getReport().getAnomalies().isEmpty() ? 1 : 0);
            r.setCreatedAt(LocalDateTime.now());
            runMapper.insert(r);
            return r.getId();
        } catch (Exception e) {
            log.warn("[经营参谋] 执行记录落库失败（不影响本次结果）: {}", e.getMessage());
            return null;
        }
    }

    public PageResult<InsightDtos.AgentRunHistoryVO> page(UserContext ctx, long pageNum, long pageSize) {
        long size = Math.min(Math.max(pageSize, 1), 50);
        long current = Math.max(pageNum, 1);
        LambdaQueryWrapper<InsightAgentRun> qw = new LambdaQueryWrapper<InsightAgentRun>()
                .eq(InsightAgentRun::getTenantId, ctx.getTenantId());
        if (!"ALL".equals(ctx.getDataScope())) {
            if (ctx.getUserId() == null) return PageResult.of(0, new ArrayList<>());
            qw.eq(InsightAgentRun::getUserId, ctx.getUserId());
        }
        qw.orderByDesc(InsightAgentRun::getId);
        Page<InsightAgentRun> page = runMapper.selectPage(new Page<>(current, size), qw);
        List<InsightDtos.AgentRunHistoryVO> list = new ArrayList<>();
        for (InsightAgentRun r : page.getRecords()) list.add(toVO(r, false));
        return PageResult.of(page.getTotal(), list);
    }

    public InsightDtos.AgentRunHistoryVO detail(UserContext ctx, Long id) {
        InsightAgentRun r = requireRun(ctx, id);
        return toVO(r, true);
    }

    /** 读取并校验归属：租户隔离 + 数据范围（仅 ALL 可看全部记录，其余账号只能看自己的记录）。 */
    public InsightAgentRun requireRun(UserContext ctx, Long id) {
        if (id == null) throw new BizException(ErrorCode.BAD_REQUEST, "id 必填");
        InsightAgentRun r = runMapper.selectOne(new LambdaQueryWrapper<InsightAgentRun>()
                .eq(InsightAgentRun::getId, id)
                .eq(InsightAgentRun::getTenantId, ctx.getTenantId())
                .last("LIMIT 1"));
        if (r == null) throw new BizException(ErrorCode.NOT_FOUND, "执行记录不存在: " + id);
        if (!"ALL".equals(ctx.getDataScope())
                && (ctx.getUserId() == null || !ctx.getUserId().equals(r.getUserId()))) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看该执行记录");
        }
        return r;
    }

    /** 解析落库的结构化报告（失败返回 null）。 */
    public InsightDtos.ReportVO reportOf(InsightAgentRun r) {
        return r == null ? null : parseReport(r.getReportJson());
    }

    private InsightDtos.AgentRunHistoryVO toVO(InsightAgentRun r, boolean withDetail) {
        InsightDtos.AgentRunHistoryVO vo = new InsightDtos.AgentRunHistoryVO();
        vo.setId(r.getId());
        vo.setRuntimeRunId(r.getRuntimeRunId());
        vo.setTokensUsed(r.getTokensUsed() == null ? 0 : r.getTokensUsed());
        vo.setFallbackReason(r.getFallbackReason());
        vo.setGoal(r.getGoal());
        vo.setPeriodKey(r.getPeriodKey());
        vo.setPeriodLabel(r.getPeriodLabel());
        vo.setReply(r.getReply());
        vo.setSource(r.getSource());
        vo.setSourceLabel(r.getSourceLabel());
        vo.setSuccess(r.getSuccess() != null && r.getSuccess() == 1);
        vo.setStepCount(r.getStepCount() == null ? 0 : r.getStepCount());
        vo.setTotalElapsedMs(r.getTotalElapsedMs() == null ? 0L : r.getTotalElapsedMs());
        vo.setCreatedAt(r.getCreatedAt());
        vo.setTriggerType(r.getTriggerType() == null ? "MANUAL" : r.getTriggerType());
        vo.setAlerted(r.getAlerted() != null && r.getAlerted() == 1);
        if (withDetail) {
            vo.getSteps().addAll(parseSteps(r.getStepsJson()));
            vo.setReport(parseReport(r.getReportJson()));
        }
        return vo;
    }

    private static String toJson(Object o) {
        if (o == null) return null;
        try {
            String s = MAPPER.writeValueAsString(o);
            return s.length() > MAX_JSON_CHARS ? s.substring(0, MAX_JSON_CHARS) : s;
        } catch (Exception e) {
            return null;
        }
    }

    private static List<InsightDtos.AgentStepVO> parseSteps(String json) {
        if (!StringUtils.hasText(json)) return new ArrayList<>();
        try {
            List<InsightDtos.AgentStepVO> list = MAPPER.readValue(json, new TypeReference<List<InsightDtos.AgentStepVO>>() {});
            return list == null ? new ArrayList<>() : list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static InsightDtos.ReportVO parseReport(String json) {
        if (!StringUtils.hasText(json)) return null;
        try {
            return MAPPER.readValue(json, InsightDtos.ReportVO.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }
}
