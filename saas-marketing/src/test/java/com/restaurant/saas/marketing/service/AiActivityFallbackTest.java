package com.restaurant.saas.marketing.service;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.marketing.dto.AiDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 大模型开启但调用失败（不可达地址）时的降级：自动回退内置规则解析，source=RULE_FALLBACK 并带告警说明。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:saas_marketing_ai_fallback_test;MODE=MySQL;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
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

    @Test
    @DisplayName("AI 不可达：降级内置规则解析，仍可生成有效草案并创建")
    void fallbackToRuleWhenLlmUnreachable() {
        UserContext ctx = new UserContext();
        ctx.setTenantId(1L);
        ctx.setUserId(9001L);
        ctx.setDataScope("ALL");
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
}
