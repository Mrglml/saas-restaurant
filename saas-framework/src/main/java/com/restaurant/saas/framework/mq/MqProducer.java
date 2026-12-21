package com.restaurant.saas.framework.mq;

/** 消息发布器抽象：RocketMQ 开启时为真实生产者；关闭时无该 Bean，调用方走同步降级。 */
public interface MqProducer {

    /**
     * 同步发送消息（payload 非字符串时序列化为 JSON）。
     *
     * @return true 发送成功（Broker 已确认）；false 未发送（未启用/启动失败/发送异常），调用方自行降级
     */
    boolean send(String topic, String tag, String key, Object payload);
}
