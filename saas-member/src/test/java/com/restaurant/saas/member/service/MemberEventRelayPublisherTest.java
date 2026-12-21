package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.framework.mq.MqProducer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 会员事件中继：事务提交后调用营销发奖、无事务立即调用、失败吞掉不阻塞主流程。 */
class MemberEventRelayPublisherTest {

    @AfterEach
    void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static MemberEventMessage msg(String eventType, String bizKey) {
        MemberEventMessage m = new MemberEventMessage();
        m.setTenantId(1L);
        m.setMemberId(1003L);
        m.setEventType(eventType);
        m.setStoreId(101L);
        m.setLevelNo(1);
        m.setTs(1797411200000L);
        m.setBizKey(bizKey);
        return m;
    }

    @Test
    void dispatchesImmediatelyWhenNoTransaction() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        when(client.dispatchRewards(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        new MemberEventRelayPublisher(client).publish(msg("REGISTER", "REG-1003"));

        ArgumentCaptor<MarketingApiDtos.DispatchReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.DispatchReq.class);
        verify(client, times(1)).dispatchRewards(cap.capture());
        MarketingApiDtos.DispatchReq req = cap.getValue();
        assertEquals(1L, req.getTenantId());
        assertEquals(1003L, req.getMemberId());
        assertEquals("REGISTER", req.getEventType());
        assertEquals("REG-1003", req.getBizKey());
        assertEquals(101L, req.getStoreId());
    }

    @Test
    void defersDispatchUntilAfterCommitInsideTransaction() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        when(client.dispatchRewards(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        TransactionSynchronizationManager.initSynchronization();
        try {
            new MemberEventRelayPublisher(client).publish(msg("SIGN_IN", "SIGNIN-1003-20261217"));
            verify(client, never()).dispatchRewards(any());
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, syncs.size());
            syncs.forEach(TransactionSynchronization::afterCommit);
            ArgumentCaptor<MarketingApiDtos.DispatchReq> cap =
                    ArgumentCaptor.forClass(MarketingApiDtos.DispatchReq.class);
            verify(client, times(1)).dispatchRewards(cap.capture());
            assertEquals("SIGN_IN", cap.getValue().getEventType());
            assertEquals("SIGNIN-1003-20261217", cap.getValue().getBizKey());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void marketingFailureIsSwallowed() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        when(client.dispatchRewards(any())).thenThrow(new RuntimeException("marketing down"));
        MemberEventRelayPublisher publisher = new MemberEventRelayPublisher(client);
        assertDoesNotThrow(() -> publisher.publish(msg("REGISTER", "REG-1003")));
        verify(client, times(1)).dispatchRewards(any());
    }

    @Test
    void levelUpIsNotDispatched() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        new MemberEventRelayPublisher(client).publish(msg("LEVEL_UP", "LEVEL-1003-2"));
        verifyNoInteractions(client);
    }

    @Test
    void bizKeyFallsBackToEventMemberTs() {
        MemberEventMessage m = msg("OPEN_CARD", "  ");
        assertEquals("OPEN_CARD-1003-1797411200000", MemberEventRelayPublisher.bizKeyOf(m));
        MemberEventMessage m2 = msg("OPEN_CARD", " CARD-1 ");
        assertEquals("CARD-1", MemberEventRelayPublisher.bizKeyOf(m2));
        MemberEventMessage m3 = msg("JOIN_MEMBER", null);
        m3.setTs(null);
        assertTrue(MemberEventRelayPublisher.bizKeyOf(m3).startsWith("JOIN_MEMBER-1003-0"));
        assertFalse(MemberEventRelayPublisher.bizKeyOf(m).isEmpty());
    }

    private static MemberEventRelayPublisher mqPublisher(MarketingFeignClient client, MqProducer producer) {
        MemberEventRelayPublisher publisher = new MemberEventRelayPublisher(client);
        ReflectionTestUtils.setField(publisher, "mqEnabled", true);
        ReflectionTestUtils.setField(publisher, "mqProducer", producer);
        return publisher;
    }

    @Test
    void mqEnabledSendsToRocketMqInsteadOfSyncFeign() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        MqProducer producer = mock(MqProducer.class);
        when(producer.send(any(), any(), any(), any())).thenReturn(true);
        mqPublisher(client, producer).publish(msg("REGISTER", "REG-1003"));

        verify(producer, times(1)).send(eq("MEMBER_EVENT"), eq("REGISTER"), eq("REG-1003"), any(MemberEventMessage.class));
        verifyNoInteractions(client);
    }

    @Test
    void mqEnabledSendsAfterCommitInsideTransaction() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        MqProducer producer = mock(MqProducer.class);
        when(producer.send(any(), any(), any(), any())).thenReturn(true);
        TransactionSynchronizationManager.initSynchronization();
        try {
            mqPublisher(client, producer).publish(msg("OPEN_CARD", "CARD-1003"));
            verify(producer, never()).send(any(), any(), any(), any());
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertEquals(1, syncs.size());
            syncs.forEach(TransactionSynchronization::afterCommit);
            verify(producer, times(1)).send(eq("MEMBER_EVENT"), eq("OPEN_CARD"), eq("CARD-1003"), any(MemberEventMessage.class));
            verifyNoInteractions(client);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void mqSendFalseFallsBackToSyncFeign() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        when(client.dispatchRewards(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        MqProducer producer = mock(MqProducer.class);
        when(producer.send(any(), any(), any(), any())).thenReturn(false);
        mqPublisher(client, producer).publish(msg("JOIN_MEMBER", "JOIN-1003"));

        verify(producer, times(1)).send(eq("MEMBER_EVENT"), eq("JOIN_MEMBER"), eq("JOIN-1003"), any(MemberEventMessage.class));
        ArgumentCaptor<MarketingApiDtos.DispatchReq> cap = ArgumentCaptor.forClass(MarketingApiDtos.DispatchReq.class);
        verify(client, times(1)).dispatchRewards(cap.capture());
        assertEquals("JOIN-1003", cap.getValue().getBizKey());
    }

    @Test
    void mqSendExceptionFallsBackToSyncFeign() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        when(client.dispatchRewards(any())).thenReturn(new MarketingApiDtos.DispatchResp());
        MqProducer producer = mock(MqProducer.class);
        when(producer.send(any(), any(), any(), any())).thenThrow(new RuntimeException("broker down"));
        MemberEventRelayPublisher publisher = mqPublisher(client, producer);
        assertDoesNotThrow(() -> publisher.publish(msg("SIGN_IN", "SIGN-1003-1")));

        verify(client, times(1)).dispatchRewards(any());
    }

    @Test
    void mqEnabledStillSkipsLevelUp() {
        MarketingFeignClient client = mock(MarketingFeignClient.class);
        MqProducer producer = mock(MqProducer.class);
        mqPublisher(client, producer).publish(msg("LEVEL_UP", "LEVEL-1003-2"));
        verifyNoInteractions(producer);
        verifyNoInteractions(client);
    }
}
