package com.restaurant.saas.member.service;

import com.restaurant.saas.api.mq.MemberEventMessage;
import com.restaurant.saas.common.util.JsonUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 会员事件发布器。M1 没有 RocketMQ，用日志实现占位；
 * TODO(M2)：替换为 RocketMQ 生产者向 Topic MEMBER_EVENT 发送（REGISTER/OPEN_CARD/JOIN_MEMBER/LEVEL_UP）。
 */
public interface MemberEventPublisher {
    void publish(MemberEventMessage message);

    @Component
    class LogMemberEventPublisher implements MemberEventPublisher {
        private static final Logger log = LoggerFactory.getLogger(LogMemberEventPublisher.class);

        @Override
        public void publish(MemberEventMessage message) {
            log.info("[MQ-TODO][MEMBER_EVENT] {}", JsonUtil.toJson(message));
        }
    }
}
