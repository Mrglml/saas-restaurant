package com.restaurant.saas.member.service;

import com.restaurant.saas.api.mq.MemberEventMessage;

/**
 * 会员事件发布器：REGISTER / OPEN_CARD / JOIN_MEMBER / LEVEL_UP / SIGN_IN / INVITE_REGISTER。
 * 由 {@link MemberEventRelayPublisher} 实现：事务提交后优先发送 RocketMQ Topic MEMBER_EVENT，
 * MQ 未启用或发送失败时降级调用营销发奖内部接口。
 */
public interface MemberEventPublisher {
    void publish(MemberEventMessage message);
}
