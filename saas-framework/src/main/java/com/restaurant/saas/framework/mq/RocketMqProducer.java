package com.restaurant.saas.framework.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.common.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;

/**
 * RocketMQ 生产者（rocketmq-client 4.9.4，兼容 RocketMQ 5.x Broker）。
 * 启动/发送失败不阻断业务：记录日志并返回 false，由调用方降级为同步处理。
 */
public class RocketMqProducer implements MqProducer, InitializingBean, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RocketMqProducer.class);

    private final MqProperties properties;
    private final String appName;
    private final ObjectMapper mapper = new ObjectMapper();
    private DefaultMQProducer producer;

    public RocketMqProducer(MqProperties properties, String appName) {
        this.properties = properties;
        this.appName = appName;
    }

    @Override
    public void afterPropertiesSet() {
        String group = StringUtils.hasText(properties.getProducerGroup())
                ? properties.getProducerGroup() : "GID_" + appName + "_producer";
        try {
            DefaultMQProducer p = new DefaultMQProducer(group);
            p.setNamesrvAddr(properties.getNameserver());
            p.setSendMsgTimeout(properties.getSendTimeoutMs());
            p.setVipChannelEnabled(false);
            p.start();
            this.producer = p;
            log.info("[MQ] RocketMQ producer started group={} namesrv={}", group, properties.getNameserver());
        } catch (Exception e) {
            this.producer = null;
            log.error("[MQ] RocketMQ producer 启动失败（将降级同步处理）: {}", e.getMessage());
        }
    }

    @Override
    public boolean send(String topic, String tag, String key, Object payload) {
        if (producer == null) return false;
        try {
            String body = payload instanceof String ? (String) payload : mapper.writeValueAsString(payload);
            Message msg = new Message(topic, StringUtils.hasText(tag) ? tag : "*",
                    StringUtils.hasText(key) ? key : "", body.getBytes(StandardCharsets.UTF_8));
            SendResult result = producer.send(msg);
            log.info("[MQ] sent topic={} tag={} key={} status={}", topic, tag, key, result.getSendStatus());
            return true;
        } catch (Exception e) {
            log.warn("[MQ] 发送失败 topic={} tag={} key={} err={}", topic, tag, key, e.getMessage());
            return false;
        }
    }

    @Override
    public void destroy() {
        if (producer != null) {
            try {
                producer.shutdown();
            } catch (Exception e) {
                log.warn("[MQ] producer shutdown error: {}", e.getMessage());
            }
        }
    }
}
