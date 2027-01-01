package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.api.mq.MqTopics;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.framework.mq.MqProducer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 会员事件发布器：事务提交后优先发送 RocketMQ Topic {@code MEMBER_EVENT}（saas.mq.enabled=true），
 * 由 saas-marketing 消费后异步发奖；MQ 未启用或发送失败时降级为同步 Feign 调用 {@code /internal/marketing/rewards/dispatch}，
 * 单机或无 MQ 环境行为不变，且不阻塞会员主流程。
 */
@Component
public class MemberEventRelayPublisher implements MemberEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(MemberEventRelayPublisher.class);

    /** 需要触发营销事件型发奖的事件类型（LEVEL_UP 仅记录日志，当前无对应奖励活动）。 */
    static final Set<String> DISPATCH_EVENTS = new HashSet<>(Arrays.asList(
            "REGISTER", "OPEN_CARD", "JOIN_MEMBER", "SIGN_IN", "INVITE_REGISTER"));

    private final MarketingFeignClient marketingFeignClient;

    @Autowired(required = false)
    private MqProducer mqProducer;

    @Value("${saas.mq.enabled:false}")
    private boolean mqEnabled;

    public MemberEventRelayPublisher(MarketingFeignClient marketingFeignClient) {
        this.marketingFeignClient = marketingFeignClient;
    }

    @Override
    public void publish(MemberEventMessage message) {
        if (message == null) return;
        log.info("[MEMBER_EVENT] {}", JsonUtil.toJson(message));
        if (!DISPATCH_EVENTS.contains(message.getEventType())) return;
        Runnable dispatch = () -> dispatchQuietly(message);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch.run();
                }
            });
        } else {
            dispatch.run();
        }
    }

    boolean dispatchQuietly(MemberEventMessage message) {
        String bizKey = bizKeyOf(message);
        if (mqEnabled && mqProducer != null) {
            boolean sent;
            try {
                sent = mqProducer.send(MqTopics.MEMBER_EVENT, message.getEventType(), bizKey, message);
            } catch (Exception e) {
                log.warn("[MEMBER_EVENT] MQ 发送异常，降级同步发奖 event={} key={} err={}",
                        message.getEventType(), bizKey, e.getMessage());
                sent = false;
            }
            if (sent) {
                log.info("[MEMBER_EVENT] MQ 已发送 topic={} tag={} key={} memberId={}",
                        MqTopics.MEMBER_EVENT, message.getEventType(), bizKey, message.getMemberId());
                return true;
            }
            log.warn("[MEMBER_EVENT] MQ 未发送成功，降级同步发奖 event={} key={}", message.getEventType(), bizKey);
        }
        return dispatchSync(message);
    }

    /** 同步降级路径：直接调用营销内部发奖接口。 */
    private boolean dispatchSync(MemberEventMessage message) {
        try {
            MarketingApiDtos.DispatchReq req = new MarketingApiDtos.DispatchReq();
            req.setTenantId(message.getTenantId());
            req.setMemberId(message.getMemberId());
            req.setEventType(message.getEventType());
            req.setBizKey(bizKeyOf(message));
            req.setStoreId(message.getStoreId());
            req.setLevelNo(message.getLevelNo());
            MarketingApiDtos.DispatchResp resp = marketingFeignClient.dispatchRewards(req);
            int applied = resp == null || resp.getApplied() == null ? 0 : resp.getApplied().size();
            log.info("[MEMBER_EVENT] dispatch event={} memberId={} bizKey={} applied={}",
                    message.getEventType(), message.getMemberId(), req.getBizKey(), applied);
            return resp!=null;
        } catch (Exception e) {
            log.warn("[MEMBER_EVENT] dispatch failed event={} memberId={} err={}",
                    message.getEventType(), message.getMemberId(), e.getMessage());
            return false;
        }
    }

    /** 幂等业务键：优先使用事件自带 bizKey，否则按 事件类型-会员-时间戳 兜底生成。 */
    static String bizKeyOf(MemberEventMessage message) {
        if (StringUtils.hasText(message.getBizKey())) return message.getBizKey().trim();
        long ts = message.getTs() == null ? 0L : message.getTs();
        return message.getEventType() + "-" + message.getMemberId() + "-" + ts;
    }
}
