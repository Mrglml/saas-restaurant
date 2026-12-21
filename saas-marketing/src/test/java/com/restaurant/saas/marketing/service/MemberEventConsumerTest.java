package com.restaurant.saas.marketing.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.mq.MqTopics;
import com.restaurant.saas.framework.mq.RocketMqConsumers;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** MEMBER_EVENT 消费端单元测试：订阅注册、消息反序列化→RewardService.dispatch、缺省 bizKey 兜底、非法消息忽略、异常向上抛触发重试。 */
class MemberEventConsumerTest {

    @Test
    void startRegistersConsumerOnMemberEventTopic() {
        RocketMqConsumers consumers = mock(RocketMqConsumers.class);
        RewardService rewardService = mock(RewardService.class);
        new MemberEventConsumer(consumers, rewardService).start();

        verify(consumers).register(eq("member-event-consumer"), eq(MqTopics.MEMBER_EVENT),
                eq(MemberEventConsumer.SUB_EXPRESSION), any());
    }

    @Test
    void onMessageDispatchesRewardRequest() {
        RocketMqConsumers consumers = mock(RocketMqConsumers.class);
        RewardService rewardService = mock(RewardService.class);
        when(rewardService.dispatch(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        MemberEventConsumer consumer = new MemberEventConsumer(consumers, rewardService);

        consumer.onMessage("{\"tenantId\":1,\"memberId\":1003,\"eventType\":\"REGISTER\","
                + "\"storeId\":101,\"levelNo\":1,\"ts\":1797411200000,\"bizKey\":\"REG-1003\"}");

        ArgumentCaptor<MarketingApiDtos.DispatchReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.DispatchReq.class);
        verify(rewardService).dispatch(cap.capture());
        MarketingApiDtos.DispatchReq req = cap.getValue();
        assertThat(req.getTenantId()).isEqualTo(1L);
        assertThat(req.getMemberId()).isEqualTo(1003L);
        assertThat(req.getEventType()).isEqualTo("REGISTER");
        assertThat(req.getBizKey()).isEqualTo("REG-1003");
        assertThat(req.getStoreId()).isEqualTo(101L);
        assertThat(req.getLevelNo()).isEqualTo(1);
    }

    @Test
    void missingBizKeyFallsBackToEventMemberTs() {
        RewardService rewardService = mock(RewardService.class);
        when(rewardService.dispatch(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        MemberEventConsumer consumer = new MemberEventConsumer(mock(RocketMqConsumers.class), rewardService);
        consumer.onMessage("{\"tenantId\":1,\"memberId\":1003,\"eventType\":\"SIGN_IN\",\"ts\":1797411200000}");

        ArgumentCaptor<MarketingApiDtos.DispatchReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.DispatchReq.class);
        verify(rewardService).dispatch(cap.capture());
        assertThat(cap.getValue().getBizKey()).isEqualTo("SIGN_IN-1003-1797411200000");
    }

    @Test
    void invalidOrIncompleteMessagesAreIgnored() {
        RewardService rewardService = mock(RewardService.class);
        MemberEventConsumer consumer = new MemberEventConsumer(mock(RocketMqConsumers.class), rewardService);
        consumer.onMessage(null);
        consumer.onMessage("  ");
        consumer.onMessage("not-json");
        consumer.onMessage("{\"tenantId\":1}");
        verifyNoInteractions(rewardService);
    }

    @Test
    void dispatchFailurePropagatesSoBrokerRetries() {
        RewardService rewardService = mock(RewardService.class);
        when(rewardService.dispatch(any())).thenThrow(new RuntimeException("member down"));
        MemberEventConsumer consumer = new MemberEventConsumer(mock(RocketMqConsumers.class), rewardService);
        assertThatThrownBy(() -> consumer.onMessage(
                "{\"tenantId\":1,\"memberId\":1003,\"eventType\":\"OPEN_CARD\",\"bizKey\":\"CARD-1003\"}"))
                .isInstanceOf(RuntimeException.class).hasMessage("member down");
    }

    @Test
    @SuppressWarnings("unchecked")
    void registeredHandlerInvokesSameDispatchPath() {
        RocketMqConsumers consumers = mock(RocketMqConsumers.class);
        RewardService rewardService = mock(RewardService.class);
        when(rewardService.dispatch(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        MemberEventConsumer consumer = new MemberEventConsumer(consumers, rewardService);
        consumer.start();
        ArgumentCaptor<Consumer<String>> handlerCap = ArgumentCaptor.forClass(Consumer.class);
        verify(consumers).register(anyString(), anyString(), anyString(), handlerCap.capture());
        handlerCap.getValue().accept("{\"tenantId\":1,\"memberId\":1001,\"eventType\":\"JOIN_MEMBER\",\"bizKey\":\"JOIN-1001\"}");
        verify(rewardService).dispatch(any());
    }
}
