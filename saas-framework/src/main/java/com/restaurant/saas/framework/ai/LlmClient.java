package com.restaurant.saas.framework.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

/**
 * OpenAI 兼容 Chat Completions 客户端（POST {baseUrl}/chat/completions）。
 * 仅依赖 JDK8 + Spring Web；不启用/未配 Key 时 isLlmAvailable()=false，调用方走本地规则兜底。
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AiProperties props;
    private final RestTemplate restTemplate;

    public LlmClient(AiProperties props) {
        this.props = props;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(Math.max(1000, props.getTimeoutMs()));
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean isLlmAvailable() {
        return props.llmReady();
    }

    public String modelName() {
        return props.getModel();
    }

    /** 调用对话补全，返回 assistant 文本；未就绪或调用失败抛 {@link LlmException}。 */
    public String chat(String systemPrompt, String userPrompt) {
        if (!props.llmReady()) {
            throw new LlmException("AI 未启用或未配置 API Key");
        }
        String url = props.getBaseUrl().replaceAll("/+$", "") + "/chat/completions";
        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", props.getModel());
        body.put("temperature", props.getTemperature());
        body.put("stream", false);
        ArrayNode messages = body.putArray("messages");
        ObjectNode sys = messages.addObject();
        sys.put("role", "system");
        sys.put("content", systemPrompt);
        ObjectNode usr = messages.addObject();
        usr.put("role", "user");
        usr.put("content", userPrompt);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(props.getApiKey().trim());
        try {
            ResponseEntity<String> resp = restTemplate.exchange(url, HttpMethod.POST,
                    new HttpEntity<>(body.toString(), headers), String.class);
            String raw = resp.getBody() == null ? "" : resp.getBody();
            JsonNode root = MAPPER.readTree(raw);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (!content.isTextual() || content.asText().trim().isEmpty()) {
                throw new LlmException("AI 返回内容为空");
            }
            return content.asText();
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[AI] LLM 调用失败 model={} url={} err={}", props.getModel(), url, e.getMessage());
            throw new LlmException("AI 服务调用失败: " + e.getMessage());
        }
    }
}
