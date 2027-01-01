package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.common.context.TraceIdHolder;
import com.restaurant.saas.api.mq.MqTopics;
import com.restaurant.saas.framework.mq.RocketMqConsumers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;

/**
 * MEMBER_EVENT 消费端（saas.mq.enabled=true 时装配）：
 * 订阅 RocketMQ Topic {@code MEMBER_EVENT}（REGISTER / OPEN_CARD / JOIN_MEMBER / SIGN_IN / INVITE_REGISTER），
 * 反序列化后调用 {@link RewardService#dispatch} 幂等发奖（按 bizKey 去重）；异常抛出触发 Broker 重试。
 */
@Component
@ConditionalOnProperty(name = "saas.mq.enabled", havingValue = "true")
public class MemberEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(MemberEventConsumer.class);
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    static final String SUB_EXPRESSION = "REGISTER || OPEN_CARD || JOIN_MEMBER || SIGN_IN || INVITE_REGISTER";

    private final RocketMqConsumers consumers;
    private final RewardService rewardService;

    public MemberEventConsumer(RocketMqConsumers consumers, RewardService rewardService) {
        this.consumers = consumers;
        this.rewardService = rewardService;
    }

    @PostConstruct
    public void start() {
        consumers.register("member-event-consumer", MqTopics.MEMBER_EVENT, SUB_EXPRESSION, this::onMessage);
    }

    /** 处理一条消息体（JSON MemberEventMessage）：发奖失败抛异常交由消费者返回 RECONSUME_LATER。 */
    void onMessage(String body) {
        if (body == null || body.trim().isEmpty()) return;
        MemberEventMessage message;
        try {
            message = MAPPER.readValue(body, MemberEventMessage.class);
        } catch (Exception e) {
            log.warn("[MEMBER_EVENT] 消息反序列化失败，忽略: {}", e.getMessage());
            return;
        }
        dispatch(message);
    }

    void dispatch(MemberEventMessage message) {
        if (message == null || message.getTenantId() == null || message.getMemberId() == null
                || message.getEventType() == null) {
            log.warn("[MEMBER_EVENT] 消息缺少 tenantId/memberId/eventType，忽略");
            return;
        }
        String trace=TraceIdHolder.normalize(message.getTraceId());
        try {
            TraceIdHolder.set(trace);
            org.slf4j.MDC.put("traceId",trace);
            log.info("event=MEMBER_EVENT trace={} type={} tenant={}",trace,message.getEventType(),message.getTenantId());
            MarketingApiDtos.DispatchReq req = new MarketingApiDtos.DispatchReq();
            req.setTenantId(message.getTenantId());
            req.setMemberId(message.getMemberId());
            req.setEventType(message.getEventType());
            req.setBizKey(bizKeyOf(message));
            req.setStoreId(message.getStoreId());
            req.setLevelNo(message.getLevelNo());
            MarketingApiDtos.DispatchResp resp = rewardService.dispatch(req);
            int applied = resp == null || resp.getApplied() == null ? 0 : resp.getApplied().size();
            log.info("[MEMBER_EVENT] consumed event={} memberId={} bizKey={} applied={}",
                    message.getEventType(), message.getMemberId(), req.getBizKey(), applied);
        } finally {
            TraceIdHolder.clear();
            org.slf4j.MDC.remove("traceId");
        }
    }

    static String bizKeyOf(MemberEventMessage message) {
        if (message.getBizKey() != null && !message.getBizKey().trim().isEmpty()) return message.getBizKey().trim();
        long ts = message.getTs() == null ? 0L : message.getTs();
        return message.getEventType() + "-" + message.getMemberId() + "-" + ts;
    }
}
