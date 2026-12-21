package com.restaurant.saas.product.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.product.dto.AiDtos;
import com.restaurant.saas.product.service.AiOrderAgentRunService;
import com.restaurant.saas.product.service.AiOrderAgentService;
import com.restaurant.saas.product.service.AiOrderAssistantService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** AI 智能客服：基础问答/规则推荐（order-assistant）与只读工具 Agent（order-agent + 执行历史）。 */
@RestController
@RequestMapping("/api/product/ai")
public class ProductAiController {

    private final AiOrderAssistantService assistantService;
    private final AiOrderAgentService agentService;
    private final AiOrderAgentRunService runLogService;

    public ProductAiController(AiOrderAssistantService assistantService, AiOrderAgentService agentService,
                               AiOrderAgentRunService runLogService) {
        this.assistantService = assistantService;
        this.agentService = agentService;
        this.runLogService = runLogService;
    }

    @PostMapping("/order-assistant")
@RequiresPermission("product:ai:use")
    public R<AiDtos.OrderAssistantVO> orderAssistant(@RequestBody(required = false) AiDtos.OrderAssistantReq req) {
        return R.ok(assistantService.assistant(UserContextHolder.require(), req));
    }

    /** 客服 Agent：一句话咨询 → 只读工具多步调用/规则规划（推荐搭配、价格试算、会员/券/订单查询），返回执行轨迹。 */
    @PostMapping("/order-agent")
@RequiresPermission("product:ai:use")
    public R<AiDtos.OrderAgentVO> orderAgent(@RequestBody(required = false) AiDtos.OrderAgentReq req) {
        return R.ok(agentService.run(UserContextHolder.require(), req));
    }

    /** 客服 Agent 执行历史（落库 ai_agent_run，分页，不含轨迹明细）。 */
    @GetMapping("/order-agent/runs")
@RequiresPermission("product:ai:use")
    public R<PageResult<AiDtos.OrderAgentHistoryVO>> orderAgentRuns(@RequestParam(defaultValue = "1") long pageNum,
                                                                   @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(runLogService.page(UserContextHolder.require(), pageNum, pageSize));
    }

    /** 客服 Agent 执行历史详情（含完整执行轨迹 steps）。 */
    @GetMapping("/order-agent/runs/{id}")
@RequiresPermission("product:ai:use")
    public R<AiDtos.OrderAgentHistoryVO> orderAgentRunDetail(@PathVariable("id") Long id) {
        return R.ok(runLogService.detail(UserContextHolder.require(), id));
    }
}
