package com.restaurant.saas.framework.mq;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** RocketMQ 开关与连接配置（saas.mq.*）；默认关闭，本地/测试无需中间件。 */
@ConfigurationProperties(prefix = "saas.mq")
public class MqProperties {

    /** 是否启用 RocketMQ 生产者/消费者（部署时设 SAAS_MQ_ENABLED=true） */
    private boolean enabled = false;
    /** NameServer 地址，多个用分号分隔 */
    private String nameserver = "127.0.0.1:9876";
    /** 生产者组名，留空时自动按应用名生成 GID_{appName}_producer */
    private String producerGroup = "";
    /** 发送超时（毫秒） */
    private int sendTimeoutMs = 3000;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getNameserver() { return nameserver; }
    public void setNameserver(String nameserver) { this.nameserver = nameserver; }
    public String getProducerGroup() { return producerGroup; }
    public void setProducerGroup(String producerGroup) { this.producerGroup = producerGroup; }
    public int getSendTimeoutMs() { return sendTimeoutMs; }
    public void setSendTimeoutMs(int sendTimeoutMs) { this.sendTimeoutMs = sendTimeoutMs; }
}
