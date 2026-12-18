package com.restaurant.saas.framework.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * AI 能力配置（OpenAI 兼容的 Chat Completions 协议）。
 * 默认关闭：不配置 API Key 时各业务服务走内置规则解析（本地可离线演示），配置后自动切换为大模型。
 */
@ConfigurationProperties(prefix = "saas.ai")
public class AiProperties {

    /** 是否启用大模型（仍需同时配置 api-key 才生效）。 */
    private boolean enabled = false;
    /** OpenAI 兼容接口根地址（如 https://api.deepseek.com/v1 、通义千问兼容模式、自建网关）。 */
    private String baseUrl = "https://api.deepseek.com/v1";
    /** 访问密钥（仅通过环境变量 AI_API_KEY 注入，禁止写入仓库）。 */
    private String apiKey = "";
    /** 模型名（如 deepseek-chat / qwen-plus）。 */
    private String model = "deepseek-chat";
    /** 读取超时（毫秒）。 */
    private int timeoutMs = 20000;
    /** 采样温度：活动解析需稳定 JSON，默认偏低。 */
    private double temperature = 0.2;

    /** 是否真正可用大模型（开关打开且关键配置齐全）。 */
    public boolean llmReady() {
        return enabled && StringUtils.hasText(apiKey) && StringUtils.hasText(baseUrl) && StringUtils.hasText(model);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }

    public double getTemperature() { return temperature; }
    public void setTemperature(double temperature) { this.temperature = temperature; }
}
