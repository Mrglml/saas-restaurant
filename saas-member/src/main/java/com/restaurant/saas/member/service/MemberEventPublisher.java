package com.restaurant.saas.member.service;

import com.restaurant.saas.api.mq.MemberEventMessage;

/**
 * 会员事件发布器（Topic MEMBER_EVENT）：REGISTER / OPEN_CARD / JOIN_MEMBER / LEVEL_UP / SIGN_IN / INVITE_REGISTER。
 * 当前实现为同步中继（{@link MemberEventRelayPublisher}）：日志 + 事务提交后调用营销发奖内部接口；
 * TODO(M3)：替换为 RocketMQ 生产者，由 saas-marketing 消费 MEMBER_EVENT 后再发奖。
 */
public interface MemberEventPublisher {
    void publish(MemberEventMessage message);
}
