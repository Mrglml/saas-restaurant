package com.restaurant.saas.api.mq;

/** RocketMQ Topic 常量（M3 异步事件）。 */
public final class MqTopics {

    /** 会员事件（REGISTER / OPEN_CARD / JOIN_MEMBER / SIGN_IN / INVITE_REGISTER / LEVEL_UP）。 */
    public static final String MEMBER_EVENT = "MEMBER_EVENT";
    /** 支付成功事件（预留：pay 回调 → 异步下游）。 */
    public static final String PAY_SUCCESS = "PAY_SUCCESS";
    /** 配置/活动变更广播（预留）。 */
    public static final String CFG_CHANGED = "CFG_CHANGED";

    private MqTopics() {
    }
}
