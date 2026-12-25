package com.restaurant.saas.insight.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.framework.security.RequiresPermission;
import com.restaurant.saas.insight.dto.InsightDtos;
import com.restaurant.saas.insight.service.InsightActionExecutionService;
import com.restaurant.saas.insight.service.InsightAgentRunService;
import com.restaurant.saas.insight.service.InsightAgentService;
import com.restaurant.saas.insight.service.InsightPatrolService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 经营参谋（门店经营分析 Agent）接口：一句话经营问题 → 跨服务取数 + 规则诊断 + 解读 → 结构化报告与行动建议；
 * 并支持「分析 → 一键转营销 Agent 执行 → 效果复盘」闭环与定时自主巡检。
 */
@RestController
@RequestMapping("/api/insight/ai")
public class InsightAiController {

    private final InsightAgentService agentService;
    private final InsightAgentRunService runLogService;
    private final InsightActionExecutionService executionService;
    private final InsightPatrolService patrolService;

    public InsightAiController(InsightAgentService agentService, InsightAgentRunService runLogService,
                               InsightActionExecutionService executionService, InsightPatrolService patrolService) {
        this.agentService = agentService;
        this.runLogService = runLogService;
        this.executionService = executionService;
        this.patrolService = patrolService;
    }

    /** 运行经营参谋：返回自然语言结论 + 结构化报告 + 执行轨迹（含运行时 runId / Token 消耗）。 */
    @PostMapping("/agent/run")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.AgentRunVO> agentRun(@RequestBody(required = false) InsightDtos.AgentRunReq req) {
        return R.ok(agentService.run(UserContextHolder.require(), req));
    }

    /** 执行历史（落库 insight_agent_run，按时间倒序分页，不含轨迹与报告明细）。 */
    @GetMapping("/agent/runs")
    @RequiresPermission("insight:ai:use")
    public R<PageResult<InsightDtos.AgentRunHistoryVO>> agentRuns(@RequestParam(defaultValue = "1") long pageNum,
                                                                  @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(runLogService.page(UserContextHolder.require(), pageNum, pageSize));
    }

    /** 执行历史详情（含完整执行轨迹 steps 与结构化报告 report）。 */
    @GetMapping("/agent/runs/{id}")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.AgentRunHistoryVO> agentRunDetail(@PathVariable("id") Long id) {
        return R.ok(runLogService.detail(UserContextHolder.require(), id));
    }

    // ===================== 分析 → 执行闭环 =====================

    /** 人工确认后把分析中的可执行建议转交营销 Agent 执行（同 run + 建议幂等，重复提交返回已有结果）。 */
    @PostMapping("/actions/execute")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.ActionExecutionVO> executeAction(@RequestBody(required = false) InsightDtos.ActionExecuteReq req) {
        return R.ok(executionService.execute(UserContextHolder.require(), req));
    }

    /** 某次分析下的所有建议执行记录（含状态与复盘结论）。 */
    @GetMapping("/runs/{id}/executions")
    @RequiresPermission("insight:ai:use")
    public R<List<InsightDtos.ActionExecutionVO>> runExecutions(@PathVariable("id") Long id) {
        return R.ok(executionService.listByRun(UserContextHolder.require(), id));
    }

    /** 建议执行记录分页（按时间倒序）。 */
    @GetMapping("/executions")
    @RequiresPermission("insight:ai:use")
    public R<PageResult<InsightDtos.ActionExecutionVO>> executions(@RequestParam(defaultValue = "1") long pageNum,
                                                                   @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(executionService.page(UserContextHolder.require(), pageNum, pageSize));
    }

    /** 单条执行记录详情。 */
    @GetMapping("/executions/{id}")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.ActionExecutionVO> executionDetail(@PathVariable("id") Long id) {
        return R.ok(executionService.detail(UserContextHolder.require(), id));
    }

    /** 执行效果复盘：未到复盘日返回 PENDING；到期后返回券发放/核销与基线对比 + 规则结论并缓存。 */
    @GetMapping("/executions/{id}/review")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.ReviewVO> reviewExecution(@PathVariable("id") Long id) {
        return R.ok(executionService.review(UserContextHolder.require(), id));
    }

    // ===================== 定时自主巡检 =====================

    /** 当前账号的巡检配置与上次巡检结果。 */
    @GetMapping("/patrol")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.PatrolConfigVO> patrolConfig() {
        return R.ok(patrolService.getConfig(UserContextHolder.require()));
    }

    /** 开启/关闭每日自动巡检并设置巡检统计周期。 */
    @PutMapping("/patrol")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.PatrolConfigVO> updatePatrol(@RequestBody(required = false) InsightDtos.PatrolConfigReq req) {
        return R.ok(patrolService.updateConfig(UserContextHolder.require(), req));
    }

    /** 立即巡检一次（结果落库并刷新巡检状态，可直接查看报告与建议）。 */
    @PostMapping("/patrol/run-now")
    @RequiresPermission("insight:ai:use")
    public R<InsightDtos.AgentRunVO> patrolRunNow(@RequestBody(required = false) InsightDtos.PatrolRunNowReq req) {
        return R.ok(patrolService.runNow(UserContextHolder.require(), req));
    }
}
