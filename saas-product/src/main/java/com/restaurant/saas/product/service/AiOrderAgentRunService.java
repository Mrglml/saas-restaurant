package com.restaurant.saas.product.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.product.dto.AiDtos;
import com.restaurant.saas.product.entity.AiAgentRun;
import com.restaurant.saas.product.mapper.AiAgentRunMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 客服 Agent 执行记录（落库 ai_agent_run）：保存咨询内容、来源（LLM/规则/降级）、是否成功、回复、步数、耗时与完整轨迹 JSON，
 * 提供按租户分页历史与详情查询。落库失败只记日志，不影响 Agent 主流程返回。
 */
@Service
public class AiOrderAgentRunService {

    private static final Logger log = LoggerFactory.getLogger(AiOrderAgentRunService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    public static final String AGENT_ORDER = "ORDER_SERVICE";
    private static final int MAX_STEPS_JSON = 120000;

    private final AiAgentRunMapper runMapper;

    public AiOrderAgentRunService(AiAgentRunMapper runMapper) {
        this.runMapper = runMapper;
    }

    /** 保存一次客服 Agent 执行记录（问 + 答），返回记录 ID（失败返回 null）。 */
    public Long saveOrderRun(UserContext ctx, String message, AiDtos.OrderAgentVO vo) {
        if (ctx == null || vo == null) return null;
        try {
            AiAgentRun r = new AiAgentRun();
            r.setTenantId(ctx.getTenantId());
            r.setAgentType(AGENT_ORDER);
            r.setUserId(ctx.getUserId() == null ? 0L : ctx.getUserId());
            String q = message == null ? "" : message.trim();
            r.setGoal(trunc(q, 600));
            r.setSource(trunc(vo.getSource(), 32));
            r.setSourceLabel(trunc(vo.getSourceLabel(), 160));
            r.setSuccess(vo.isSuccess() ? 1 : 0);
            r.setReply(trunc(vo.getReply(), 2000));
            r.setStepCount(vo.getSteps() == null ? 0 : vo.getSteps().size());
            r.setTotalElapsedMs(vo.getTotalElapsedMs());
            r.setActivityIds("");
            r.setSegmentId(null);
            r.setStepsJson(stepsJson(vo.getSteps()));
            r.setRuntimeRunId(trunc(vo.getRuntimeRunId(), 64));
            r.setTokensUsed(vo.getTokensUsed() == null ? 0 : vo.getTokensUsed());
            r.setFallbackReason(trunc(vo.getFallbackReason(), 64));
            r.setCreatedAt(LocalDateTime.now());
            runMapper.insert(r);
            return r.getId();
        } catch (Exception e) {
            log.warn("[客服 Agent] 执行记录落库失败（不影响本次结果）: {}", e.getMessage());
            return null;
        }
    }

    public PageResult<AiDtos.OrderAgentHistoryVO> page(UserContext ctx, long pageNum, long pageSize) {
        long size = Math.min(Math.max(pageSize, 1), 50);
        long current = Math.max(pageNum, 1);
        LambdaQueryWrapper<AiAgentRun> qw = new LambdaQueryWrapper<AiAgentRun>()
                .eq(AiAgentRun::getTenantId, ctx.getTenantId())
                .eq(AiAgentRun::getAgentType, AGENT_ORDER);
        // 数据范围：仅 ALL 可看本租户全部执行记录；其余按执行人收敛
        if (!"ALL".equals(ctx.getDataScope())) {
            if (ctx.getUserId() == null) return PageResult.of(0, new ArrayList<>());
            qw.eq(AiAgentRun::getUserId, ctx.getUserId());
        }
        qw.orderByDesc(AiAgentRun::getId);
        Page<AiAgentRun> page = runMapper.selectPage(new Page<>(current, size), qw);
        List<AiDtos.OrderAgentHistoryVO> list = new ArrayList<>();
        for (AiAgentRun r : page.getRecords()) list.add(toVO(r, false));
        return PageResult.of(page.getTotal(), list);
    }

    public AiDtos.OrderAgentHistoryVO detail(UserContext ctx, Long id) {
        if (id == null) throw new BizException(ErrorCode.BAD_REQUEST, "id 必填");
        AiAgentRun r = runMapper.selectOne(new LambdaQueryWrapper<AiAgentRun>()
                .eq(AiAgentRun::getId, id)
                .eq(AiAgentRun::getTenantId, ctx.getTenantId())
                .eq(AiAgentRun::getAgentType, AGENT_ORDER)
                .last("LIMIT 1"));
        if (r == null) throw new BizException(ErrorCode.NOT_FOUND, "执行记录不存在: " + id);
        // 数据范围：非 ALL 仅可读本人执行记录，他人记录 40301（跨租户仍 40401）
        if (!"ALL".equals(ctx.getDataScope())
                && (ctx.getUserId() == null || !ctx.getUserId().equals(r.getUserId()))) {
            throw new BizException(ErrorCode.FORBIDDEN, "无权查看该执行记录");
        }
        return toVO(r, true);
    }

    private AiDtos.OrderAgentHistoryVO toVO(AiAgentRun r, boolean withSteps) {
        AiDtos.OrderAgentHistoryVO vo = new AiDtos.OrderAgentHistoryVO();
        vo.setId(r.getId());
        vo.setRuntimeRunId(r.getRuntimeRunId());
        vo.setTokensUsed(r.getTokensUsed() == null ? 0 : r.getTokensUsed());
        vo.setFallbackReason(r.getFallbackReason());
        vo.setMessage(r.getGoal());
        vo.setReply(r.getReply());
        vo.setSource(r.getSource());
        vo.setSourceLabel(r.getSourceLabel());
        vo.setSuccess(r.getSuccess() != null && r.getSuccess() == 1);
        vo.setStepCount(r.getStepCount() == null ? 0 : r.getStepCount());
        vo.setTotalElapsedMs(r.getTotalElapsedMs() == null ? 0L : r.getTotalElapsedMs());
        vo.setCreatedAt(r.getCreatedAt());
        if (withSteps) vo.getSteps().addAll(parseSteps(r.getStepsJson()));
        return vo;
    }

    private static String stepsJson(List<AiDtos.OrderAgentStepVO> steps) {
        if (steps == null || steps.isEmpty()) return "[]";
        try {
            String s = MAPPER.writeValueAsString(steps);
            return s.length() > MAX_STEPS_JSON ? s.substring(0, MAX_STEPS_JSON) : s;
        } catch (Exception e) {
            return "[]";
        }
    }

    private static List<AiDtos.OrderAgentStepVO> parseSteps(String json) {
        if (!StringUtils.hasText(json)) return new ArrayList<>();
        try {
            List<AiDtos.OrderAgentStepVO> list = MAPPER.readValue(json, new TypeReference<List<AiDtos.OrderAgentStepVO>>() {});
            return list == null ? new ArrayList<>() : list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }
}
