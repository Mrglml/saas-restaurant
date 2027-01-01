package com.restaurant.saas.insight.service;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.restaurant.saas.api.insight.InsightApiDtos.*;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.supply.SupplyFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.framework.ai.LlmClient;
import com.restaurant.saas.insight.dto.OwnerDtos.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OwnerAdvisorTest {
    private final TradeFeignClient trade = mock(TradeFeignClient.class);
    private final MemberFeignClient member = mock(MemberFeignClient.class);
    private final MarketingFeignClient marketing = mock(MarketingFeignClient.class);
    private final OrgFeignClient org = mock(OrgFeignClient.class);
    private final LlmClient llm = mock(LlmClient.class);
    private final ProductFeignClient product = mock(ProductFeignClient.class);
    private final SupplyFeignClient supply = mock(SupplyFeignClient.class);
    private final InsightDataGateway gateway = new InsightDataGateway(trade, member, marketing, product, org, supply, new InsightProperties());
    private final OwnerAdvisor advisor = new OwnerAdvisor(gateway, llm);
    private final UserContext user = new UserContext();
    private final Ask request = new Ask();
    private final OrgStoreDTO store = new OrgStoreDTO();

    OwnerAdvisorTest() {
        user.setTenantId(12L);
        user.setDataScope("ALL");
        request.setQuestion("怎么做促销？");
        store.setTenantId(12L);
        store.setId(3L);
        store.setName("西湖店");
        store.setBrandId(7L);
        store.setContactPhone("13900000001");
    }

    private void model(String raw) {
        when(llm.isLlmAvailable()).thenReturn(true);
        when(llm.modelName()).thenReturn("test-chat");
        when(llm.chatWithTools(anyString(), any(ArrayNode.class), isNull()))
                .thenReturn(new LlmClient.ChatResult(raw, Collections.emptyList()));
    }

    @Test void scopedConversationUsesFreshFactsAndNoWriteTools() {
        request.setStoreId(3L);
        when(org.listStores(Collections.singletonList(3L), null)).thenReturn(Collections.singletonList(store));
        TradeReport report = new TradeReport();
        report.getCurrent().setOrderCount(6);
        when(trade.insightReport(eq(12L),anyString(),anyString(),eq("STORE"),isNull(),eq(Collections.singletonList(3L)))).thenReturn(report);
        MemberHealth health = new MemberHealth();
        health.setDormantMembers(46);
        when(member.insightHealth(eq(12L),anyString(),anyString(),eq("STORE"),isNull(),eq(Collections.singletonList(3L)),eq(30))).thenReturn(health);
        CouponEffect coupons = new CouponEffect();
        coupons.setGranted(153);
        when(marketing.insightCouponEffect(eq(12L),anyString(),anyString(),eq("STORE"),isNull(),eq(Collections.singletonList(3L)))).thenReturn(coupons);
        Turn turn = new Turn();
        turn.setQuestion("预算100元，老客怎么留？");
        turn.setAnswer("先当面问口味");
        request.getHistory().add(turn);
        request.setQuestion("不打折怎么做，前台怎么说？13800000000");
        model("{\"answer\":\"问问口味\",\"steps\":[\"结账时问\",null],\"script\":\"今天还合口吗？\",\"source\":\"fake\"}");
        Advice reply = advisor.ask(user, request);
        assertEquals("INSIGHT_LLM", reply.getSource());
        assertEquals("test-chat", reply.getModel());
        assertEquals("今天还合口吗？", reply.getScript());
        assertEquals(1, reply.getSteps().size());
        ArgumentCaptor<ArrayNode> input = ArgumentCaptor.forClass(ArrayNode.class);
        verify(llm).chatWithTools(anyString(), input.capture(), isNull());
        String text = input.getValue().toString();
        for (String fact : new String[]{"西湖店","6 单","46 位","153 张","暂停加发","预算100元","先当面问口味","不打折"}) {
            assertTrue(text.contains(fact), fact);
        }
        assertFalse(text.contains("13800000000"));
        assertFalse(text.contains("13900000001"));
    }

    @Test void procurementUsesOnlyAuthorizedSingleStoreAggregates() {
        request.setQuestion("明天要采购什么？");
        request.setStoreId(3L);
        when(org.listStores(Collections.singletonList(3L), null)).thenReturn(Collections.singletonList(store));
        assertTrue(advisor.ask(user,request).getAnswer().contains("无权"));
        verifyNoInteractions(product);
        user.setPermissions(Collections.singletonList("product:store:*"));
        when(supply.restock(12L,3L)).thenReturn(Collections.singletonList("明日补货缺口约 48 元"));
        assertTrue(advisor.ask(user,request).getAnswer().contains("48 元"));
        request.setStoreId(null);
        assertTrue(advisor.ask(user,request).getAnswer().contains("选择具体门店"));
        verify(supply,times(1)).restock(12L,3L);
    }

    @Test void invalidOrExcessiveHistoryRejectedBeforeIo() {
        request.setQuestion("  ");
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        request.setQuestion("怎么做？");
        request.setPeriod("invalid");
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        request.setPeriod("last_7_days");
        request.setHistory(Collections.nCopies(5, new Turn()));
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        verifyNoInteractions(trade, member, marketing, llm, org);
    }

    @Test void deniedStoreAndMissingScopeNeverReachModel() {
        request.setStoreId(3L);
        user.setDataScope("CUSTOM");
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        user.setStoreIds(Collections.singletonList(8L));
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        user.setDataScope("BRAND");
        user.setBrandId(9L);
        when(org.listStores(anyList(), eq(9L))).thenReturn(Collections.singletonList(store));
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        user.setDataScope("ALL");
        store.setTenantId(13L);
        when(org.listStores(anyList(), isNull())).thenReturn(Collections.singletonList(store));
        assertThrows(BizException.class, () -> advisor.ask(user, request));
        verifyNoInteractions(trade, member, marketing, llm);
    }

    @Test void brandDrillDownUsesBothFiltersAndNoGlobalMemberStats() {
        user.setDataScope("BRAND");
        user.setBrandId(7L);
        request.setStoreId(3L);
        when(org.listStores(anyList(), eq(7L))).thenReturn(Collections.singletonList(store));
        Advice reply = advisor.ask(user, request);
        verify(trade).insightReport(eq(12L),anyString(),anyString(),eq("BRAND"),eq(7L),eq(Collections.singletonList(3L)));
        verifyNoInteractions(member, marketing);
        assertTrue(reply.getEvidence().toString().contains("没有可用的会员统计"));
        assertTrue(reply.getEvidence().toString().contains("交易数据不可用"));
    }

    @Test void badOutputAndClaimsNeverPretendToBeModelAdvice() {
        CouponEffect coupons = new CouponEffect();
        coupons.setGranted(40);
        when(marketing.insightCouponEffect(eq(12L),anyString(),anyString(),eq("ALL"),isNull(),isNull())).thenReturn(coupons);
        for (String raw : new String[]{"not json", "{}", "{\"answer\":\"已经帮你群发\"}", "{\"answer\":1}"}) {
            model(raw);
            Advice reply = advisor.ask(user, request);
            assertEquals("LOCAL", reply.getSource());
            assertNull(reply.getModel());
            assertTrue(reply.getAnswer().contains("别加发"));
        }
    }

    @Test void shortCopyDoesNotBringBackTheWholePlan() {
        request.setQuestion("不打折，给我一句自然点的话。");
        model("{\"answer\":\"先说一句\",\"script\":\"今天口味合适吗？\",\"steps\":[\"一周试十桌\"],\"cost\":\"0元\"}");
        Advice reply = advisor.ask(user, request);
        assertEquals("今天口味合适吗？", reply.getAnswer());
        assertTrue(reply.getSteps().isEmpty());
        assertNull(reply.getCost());
        assertNull(reply.getScript());
    }

    @Test void retriesUnverifiedWaitOrSeatingPromisesOnlyOnce() {
        request.setQuestion("第一次来怎么说？");
        when(llm.isLlmAvailable()).thenReturn(true);
        when(llm.chatWithTools(anyString(), any(ArrayNode.class), isNull()))
                .thenReturn(new LlmClient.ChatResult("{\"answer\":\"中午来不用等太久\"}", Collections.emptyList()))
                .thenReturn(new LlmClient.ChatResult("{\"answer\":\"下次给您留个位。\"}", Collections.emptyList()));
        Advice reply = advisor.ask(user, request);
        verify(llm,times(2)).chatWithTools(anyString(), any(ArrayNode.class), isNull());
        assertEquals("LOCAL",reply.getSource());
        assertFalse(reply.getAnswer().contains("留个位"));
    }

    @Test void parallelSourcesShareTraceAndIsolateFailures() {
        java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.atomic.AtomicReference<String> child=new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(call->{
            child.set(com.restaurant.saas.common.context.TraceIdHolder.get());
            entered.countDown();
            if(!entered.await(2,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("serial");
            return new TradeReport();
        }).when(trade).insightReport(eq(12L),anyString(),anyString(),eq("ALL"),isNull(),isNull());
        doAnswer(call->{
            entered.countDown();
            if(!entered.await(2,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("serial");
            return new MemberHealth();
        }).when(member).insightHealth(eq(12L),anyString(),anyString(),eq("ALL"),isNull(),isNull(),anyInt());
        doThrow(new IllegalStateException("offline")).when(marketing).insightCouponEffect(
                eq(12L),anyString(),anyString(),eq("ALL"),isNull(),isNull());
        com.restaurant.saas.common.context.TraceIdHolder.set("test-parallel");
        try {
            InsightSnapshot snapshot=gateway.loadForOwner(user,InsightPeriod.resolve("last_7_days"),null);
            assertNotNull(snapshot.getTrade());
            assertNotNull(snapshot.getMemberHealth());
            assertNull(snapshot.getCouponEffect());
            assertEquals("test-parallel",child.get());
            assertTrue(snapshot.getWarnings().contains("营销数据暂不可用"));
        } finally {
            com.restaurant.saas.common.context.TraceIdHolder.clear();
        }
    }

    @org.junit.jupiter.api.AfterEach void stopReaders(){gateway.shutdown();}
}
