package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.AiDtos;
import com.restaurant.saas.marketing.service.AiActivityAssistantService;
import com.restaurant.saas.marketing.service.AiAgentRunService;
import com.restaurant.saas.marketing.service.AiMarketingAgentService;
import com.restaurant.saas.common.result.PageResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** AI 营销活动助手：自然语言/语音 → 活动草案 → 确认创建（草稿或创建并启用）。 */
@RestController
@RequestMapping("/api/marketing/ai")
public class MarketingAiController {

    private final AiActivityAssistantService assistantService;
    private final AiMarketingAgentService agentService;
    private final AiAgentRunService runLogService;

    public MarketingAiController(AiActivityAssistantService assistantService, AiMarketingAgentService agentService,
                                 AiAgentRunService runLogService) {
        this.assistantService = assistantService;
        this.agentService = agentService;
        this.runLogService = runLogService;
    }

    @PostMapping("/activity/draft")
@RequiresPermission("marketing:ai:use")
    public R<AiDtos.ActivityDraftVO> draft(@RequestBody(required = false) AiDtos.ActivityAssistantReq req) {
        return R.ok(assistantService.draft(UserContextHolder.require(), req));
    }

    @PostMapping("/activity/create")
@RequiresPermission("marketing:ai:use")
    public R<AiDtos.ActivityCreateResultVO> create(@RequestBody(required = false) AiDtos.ActivityConfirmReq req) {
        return R.ok(assistantService.create(UserContextHolder.require(), req));
    }

    /** AI 营销 Agent：一句话目标 → 多步工具调用/规则规划（建分群→建券→定向发券→启用→执行→汇总），返回执行轨迹。 */
    @PostMapping("/agent/run")
@RequiresPermission("marketing:ai:use")
    public R<AiDtos.AgentRunVO> agentRun(@RequestBody(required = false) AiDtos.AgentRunReq req) {
        return R.ok(agentService.run(UserContextHolder.require(), req));
    }

    /** Agent 执行历史（落库 ai_agent_run，按时间倒序分页，不含轨迹明细）。 */
    @GetMapping("/agent/runs")
@RequiresPermission("marketing:ai:use")
    public R<PageResult<AiDtos.AgentRunHistoryVO>> agentRuns(@RequestParam(defaultValue = "1") long pageNum,
                                                             @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(runLogService.page(UserContextHolder.require(), pageNum, pageSize));
    }

    /** Agent 执行历史详情（含完整执行轨迹 steps）。 */
    @GetMapping("/agent/runs/{id}")
@RequiresPermission("marketing:ai:use")
    public R<AiDtos.AgentRunHistoryVO> agentRunDetail(@PathVariable("id") Long id) {
        return R.ok(runLogService.detail(UserContextHolder.require(), id));
    }
}
