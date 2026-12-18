package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.AiDtos;
import com.restaurant.saas.marketing.service.AiActivityAssistantService;
import com.restaurant.saas.marketing.service.AiMarketingAgentService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** AI 营销活动助手：自然语言/语音 → 活动草案 → 确认创建（草稿或创建并启用）。 */
@RestController
@RequestMapping("/api/marketing/ai")
public class MarketingAiController {

    private final AiActivityAssistantService assistantService;
    private final AiMarketingAgentService agentService;

    public MarketingAiController(AiActivityAssistantService assistantService, AiMarketingAgentService agentService) {
        this.assistantService = assistantService;
        this.agentService = agentService;
    }

    @PostMapping("/activity/draft")
    public R<AiDtos.ActivityDraftVO> draft(@RequestBody(required = false) AiDtos.ActivityAssistantReq req) {
        return R.ok(assistantService.draft(UserContextHolder.require(), req));
    }

    @PostMapping("/activity/create")
    public R<AiDtos.ActivityCreateResultVO> create(@RequestBody(required = false) AiDtos.ActivityConfirmReq req) {
        return R.ok(assistantService.create(UserContextHolder.require(), req));
    }

    /** AI 营销 Agent：一句话目标 → 多步工具调用/规则规划（建分群→建券→定向发券→启用→执行→汇总），返回执行轨迹。 */
    @PostMapping("/agent/run")
    public R<AiDtos.AgentRunVO> agentRun(@RequestBody(required = false) AiDtos.AgentRunReq req) {
        return R.ok(agentService.run(UserContextHolder.require(), req));
    }
}
