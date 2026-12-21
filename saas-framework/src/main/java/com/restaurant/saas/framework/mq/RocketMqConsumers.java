package com.restaurant.saas.framework.mq;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * RocketMQ 消费者注册器（saas.mq.enabled=true 时装配）：业务服务在 @PostConstruct 注册监听。
 * 消费组按 GID_{appName}_{name} 生成；handler 抛异常返回 RECONSUME_LATER 由 Broker 重试（业务侧按 bizKey 幂等）。
 */
public class RocketMqConsumers implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RocketMqConsumers.class);

    private final MqProperties properties;
    private final String appName;
    private final List<DefaultMQPushConsumer> consumers = new ArrayList<>();

    public RocketMqConsumers(MqProperties properties, String appName) {
        this.properties = properties;
        this.appName = appName;
    }

    public synchronized void register(String name, String topic, String subExpression, Consumer<String> handler) {
        int maxAttempts = 3;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            DefaultMQPushConsumer consumer = null;
            try {
                consumer = new DefaultMQPushConsumer("GID_" + appName + "_" + name);
                consumer.setNamesrvAddr(properties.getNameserver());
                consumer.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
                consumer.subscribe(topic, subExpression);
                consumer.registerMessageListener((MessageListenerConcurrently) (msgs, context) -> {
                    for (MessageExt m : msgs) {
                        String body = new String(m.getBody(), StandardCharsets.UTF_8);
                        try {
                            handler.accept(body);
                        } catch (Exception e) {
                            log.warn("[MQ] consume failed topic={} group=GID_{}_{} msgId={} err={}（将重试）",
                                    topic, appName, name, m.getMsgId(), e.getMessage());
                            return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                        }
                    }
                    return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
                });
                consumer.start();
                consumers.add(consumer);
                log.info("[MQ] RocketMQ consumer started group=GID_{}_{} topic={} sub={}",
                        appName, name, topic, subExpression);
                return;
            } catch (Exception e) {
                if (consumer != null) {
                    try {
                        consumer.shutdown();
                    } catch (Exception ignore) {
                        // ignore shutdown failure
                    }
                }
                log.warn("[MQ] RocketMQ consumer 启动失败（第 {}/{} 次）group=GID_{}_{} topic={}: {}",
                        attempt, maxAttempts, appName, name, topic, e.getMessage());
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(2000L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                } else {
                    log.error("[MQ] RocketMQ consumer 最终启动失败 group=GID_{}_{} topic={}（重启对应服务可恢复）",
                            appName, name, topic);
                }
            }
        }
    }

    @Override
    public synchronized void destroy() {
        for (DefaultMQPushConsumer c : consumers) {
            try {
                c.shutdown();
            } catch (Exception e) {
                log.warn("[MQ] consumer shutdown error: {}", e.getMessage());
            }
        }
        consumers.clear();
    }
}
