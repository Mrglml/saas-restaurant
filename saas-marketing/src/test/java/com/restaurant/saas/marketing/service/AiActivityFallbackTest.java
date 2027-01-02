package com.restaurant.saas.marketing.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.marketing.dto.AiDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 大模型开启但调用失败（不可达地址）时的降级：
 * 1) 活动草案接口回退内置规则解析（source=RULE_FALLBACK）并带告警；
 * 2) 营销 Agent 在尚未执行任何工具前整体降级为内置多步规划（source=AGENT_RULE_FALLBACK）。
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "GITHUB_ACTIONS", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:mysql://127.0.0.1:33306/saas_marketing?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true",
        "saas.coupon.expire-interval-ms=3600000",
        "saas.ai.enabled=true",
        "saas.ai.api-key=test-key",
        "saas.ai.base-url=http://127.0.0.1:1",
        "saas.ai.model=test-model",
        "saas.ai.timeout-ms=800",
        "logging.level.root=WARN"
})
class AiActivityFallbackTest {

    @Autowired
    private AiActivityAssistantService assistantService;
    @Autowired
    private AiMarketingAgentService agentService;

    private UserContext ctx() {
        UserContext ctx = new UserContext();
        ctx.setTenantId(1L);
        ctx.setUserId(9001L);
        ctx.setDataScope("ALL");
        return ctx;
    }

    @Test
    @DisplayName("AI 不可达：活动草案降级内置规则解析，仍可生成有效草案并创建")
    void fallbackToRuleWhenLlmUnreachable() {
        UserContext ctx = ctx();
        AiDtos.ActivityAssistantReq req = new AiDtos.ActivityAssistantReq();
        req.setText("满100减20，明天开始，持续7天");
        AiDtos.ActivityDraftVO d = assistantService.draft(ctx, req);
        assertThat(d.isValid()).isTrue();
        assertThat(d.getSource()).isEqualTo("RULE_FALLBACK");
        assertThat(d.getSourceLabel()).contains("已降级");
        assertThat(d.getWarnings()).anyMatch(w -> w.contains("大模型调用失败"));
        assertThat(d.getActivityType()).isEqualTo("ORDER_FULL_REDUCE");
        assertThat(d.getRuleJson().path("thresholdAmount").decimalValue()).isEqualByComparingTo("100");

        AiDtos.ActivityConfirmReq confirm = new AiDtos.ActivityConfirmReq();
        confirm.setActivityType(d.getActivityType());
        confirm.setName(d.getName());
        confirm.setDescription(d.getDescription());
        confirm.setScopeType(d.getScopeType());
        confirm.setRuleJson(d.getRuleJson());
        confirm.setStartTime(d.getStartTime());
        confirm.setEndTime(d.getEndTime());
        confirm.setEnable(false);
        AiDtos.ActivityCreateResultVO r = assistantService.create(ctx, confirm);
        assertThat(r.getActivity().getId()).isNotNull();
        assertThat(r.getActivity().getStatus()).isEqualTo("DRAFT");
    }

    @Test
    @DisplayName("Agent：大模型不可达时降级内置多步规划（AGENT_RULE_FALLBACK），目标仍完成")
    void agentFallsBackToRulePlanning() {
        AiDtos.AgentRunReq req = new AiDtos.AgentRunReq();
        req.setGoal("创建一个满100减20的活动，明天开始，持续7天");
        AiDtos.AgentRunVO vo = agentService.run(ctx(), req);
        assertThat(vo.isSuccess()).isTrue();
        assertThat(vo.getSource()).isEqualTo("AGENT_RULE_FALLBACK");
        assertThat(vo.getSourceLabel()).contains("已降级");
        assertThat(vo.getReply()).startsWith("（大模型调用失败，已降级为内置多步规划）").contains("已完成").contains("草稿");
        assertThat(vo.getActivityIds()).hasSize(1);
        assertThat(vo.getSteps()).anyMatch(s -> "validate_activity_rule".equals(s.getTool()) && Boolean.TRUE.equals(s.getOk()));
        assertThat(vo.getSteps()).anyMatch(s -> "create_activity".equals(s.getTool()) && Boolean.TRUE.equals(s.getOk()));
    }
}
