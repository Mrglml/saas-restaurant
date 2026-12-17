package com.restaurant.saas.member.service;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.common.util.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 会员事件同步中继（M2 无 RocketMQ 的过渡实现）。
 * <p>1. 记录事件日志；2. 对营销发奖类事件（REGISTER / OPEN_CARD / JOIN_MEMBER / SIGN_IN / INVITE_REGISTER）
 * 在<b>事务提交后</b>同步调用 saas-marketing 内部接口 {@code /internal/marketing/rewards/dispatch}，
 * 避免营销回调会员服务（发积分/成长值）时读到未提交的会员行；失败仅告警，不阻塞会员主流程。
 * <p>TODO(M3)：替换为 RocketMQ 生产者，由 saas-marketing 消费 MEMBER_EVENT 后异步发奖。
 */
@Component
public class MemberEventRelayPublisher implements MemberEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(MemberEventRelayPublisher.class);

    /** 需要触发营销事件型发奖的事件类型（LEVEL_UP 仅记录日志，当前无对应奖励活动）。 */
    private static final Set<String> DISPATCH_EVENTS = new HashSet<>(Arrays.asList(
            "REGISTER", "OPEN_CARD", "JOIN_MEMBER", "SIGN_IN", "INVITE_REGISTER"));

    private final MarketingFeignClient marketingFeignClient;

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

    private void dispatchQuietly(MemberEventMessage message) {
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
        } catch (Exception e) {
            log.warn("[MEMBER_EVENT] dispatch failed event={} memberId={} err={}",
                    message.getEventType(), message.getMemberId(), e.getMessage());
        }
    }

    /** 幂等业务键：优先使用事件自带 bizKey，否则按 事件类型-会员-时间戳 兜底生成。 */
    static String bizKeyOf(MemberEventMessage message) {
        if (StringUtils.hasText(message.getBizKey())) return message.getBizKey().trim();
        long ts = message.getTs() == null ? 0L : message.getTs();
        return message.getEventType() + "-" + message.getMemberId() + "-" + ts;
    }
}
