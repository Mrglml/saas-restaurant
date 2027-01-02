package com.restaurant.saas.insight.controller;

import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.insight.controller.AssistantIntentController.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AssistantIntentControllerTest {
    private final LlmClient llm = mock(LlmClient.class);
    private final AssistantIntentController controller = new AssistantIntentController(llm);

    private Question question(Area area) {
        Question q = new Question();
        q.setArea(area);
        q.setText("今天心情不好");
        q.setPrevious("上次给 13812345678 发过券");
        return q;
    }

    @Test void smallTalkNeedsNoStoreAccessAndRedactsContacts() {
        when(llm.isLlmAvailable()).thenReturn(true);
        when(llm.chat(anyString(), anyString())).thenReturn("{\"kind\":\"REPLY\",\"reply\":\"辛苦了，想聊聊吗？\"}");
        Decision result = controller.decide(1L, question(Area.OWNER));
        assertEquals("REPLY", result.getKind());
        assertEquals("辛苦了，想聊聊吗？", result.getReply());
        verify(llm).chat(anyString(), argThat(value -> value.contains("[隐藏]") && !value.contains("13812345678")));
    }

    @Test void executionNeverInheritsOldInstructions() {
        when(llm.isLlmAvailable()).thenReturn(true);
        when(llm.chat(anyString(), anyString())).thenReturn("{\"kind\":\"TASK\"}");
        Question q = question(Area.EXECUTE);
        q.setText("创建满100减10的活动");
        assertEquals("TASK", controller.decide(1L, q).getKind());
        verify(llm).chat(anyString(), argThat(value -> !value.contains("上次")));
    }

    @Test void rejectInventedActionsAndBrokenResponses() {
        when(llm.isLlmAvailable()).thenReturn(true);
        when(llm.chat(anyString(), anyString())).thenReturn(
                "{\"kind\":\"REPLY\",\"reply\":\"我已经帮你发券了\"}", "TASK",
                "{\"kind\":\"TASK\"} {}", "{\"kind\":\"REPLY\",\"reply\":\"13812345678\"}");
        for (int i=0; i<4; i++) assertEquals("UNAVAILABLE", controller.decide(1L, question(Area.CENTER)).getKind());
    }

    @Test void offlineAndValidation() {
        Question q = question(Area.ORDER);
        assertEquals("UNAVAILABLE", controller.decide(1L, q).getKind());
        q.setText("  ");
        assertThrows(BizException.class, () -> controller.decide(1L, q));
        verify(llm, never()).chat(anyString(), anyString());
    }
}
