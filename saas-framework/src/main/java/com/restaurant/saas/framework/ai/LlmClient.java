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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * OpenAI 兼容 Chat Completions 客户端（POST {baseUrl}/chat/completions）。
 * 仅依赖 JDK8 + Spring Web；不启用/未配 Key 时 isLlmAvailable()=false，调用方走本地规则兜底。
 * 同时支持普通对话 {@link #chat} 与 Function Calling / 工具调用 {@link #chatWithTools}。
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
        ArrayNode messages = MAPPER.createArrayNode();
        ObjectNode usr = messages.addObject();
        usr.put("role", "user");
        usr.put("content", userPrompt);
        ChatResult res = chatWithTools(systemPrompt, messages, null, true);
        if (res.getContent() == null || res.getContent().trim().isEmpty()) {
            throw new LlmException("AI 返回内容为空");
        }
        return res.getContent();
    }

    /**
     * 带工具（Function Calling）的对话补全。
     *
     * @param systemPrompt 系统提示
     * @param messages     非 system 的消息数组（user / assistant(tool_calls) / tool）
     * @param tools        OpenAI tools 定义数组（可为 null）
     * @return assistant 文本内容与工具调用列表（二者可能同时存在或仅其一）
     */
    public ChatResult chatWithTools(String systemPrompt, ArrayNode messages, ArrayNode tools) {
        return chatWithTools(systemPrompt, messages, tools, false);
    }

    private ChatResult chatWithTools(String systemPrompt, ArrayNode messages, ArrayNode tools, boolean allowEmptyContent) {
        if (!props.llmReady()) {
            throw new LlmException("AI 未启用或未配置 API Key");
        }
        String url = props.getBaseUrl().replaceAll("/+$", "") + "/chat/completions";
        ObjectNode body = MAPPER.createObjectNode();
        body.put("model", props.getModel());
        body.put("temperature", props.getTemperature());
        body.put("stream", false);
        ArrayNode all = body.putArray("messages");
        if (systemPrompt != null) {
            ObjectNode sys = all.addObject();
            sys.put("role", "system");
            sys.put("content", systemPrompt);
        }
        if (messages != null) {
            for (JsonNode m : messages) all.add(m);
        }
        if (tools != null && tools.size() > 0) {
            body.set("tools", tools);
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(props.getApiKey().trim());
        try {
            ResponseEntity<String> resp = restTemplate.exchange(url, HttpMethod.POST,
                    new HttpEntity<>(body.toString(), headers), String.class);
            String raw = resp.getBody() == null ? "" : resp.getBody();
            JsonNode root = MAPPER.readTree(raw);
            JsonNode message = root.path("choices").path(0).path("message");
            JsonNode contentNode = message.path("content");
            String content = contentNode.isTextual() ? contentNode.asText() : null;
            List<ToolCall> calls = new ArrayList<>();
            JsonNode tcNode = message.path("tool_calls");
            if (tcNode.isArray()) {
                for (JsonNode tc : tcNode) {
                    String id = tc.path("id").asText("");
                    JsonNode fn = tc.path("function");
                    String name = fn.path("name").asText("");
                    String args = fn.path("arguments").isTextual() ? fn.path("arguments").asText() : fn.path("arguments").toString();
                    if (!name.isEmpty()) calls.add(new ToolCall(id, name, args == null ? "{}" : args));
                }
            }
            if (!allowEmptyContent && (content == null || content.trim().isEmpty()) && calls.isEmpty()) {
                throw new LlmException("AI 返回内容与工具调用均为空");
            }
            int totalTokens = root.path("usage").path("total_tokens").asInt(0);
            return new ChatResult(content, calls, totalTokens);
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            log.warn("[AI] LLM 调用失败 model={} url={} err={}", props.getModel(), url, e.getMessage());
            throw new LlmException("AI 服务调用失败: " + e.getMessage());
        }
    }

    /** 工具调用结果（OpenAI tools/function calling）。 */
    public static class ToolCall {
        private final String id;
        private final String name;
        private final String arguments;

        public ToolCall(String id, String name, String arguments) {
            this.id = id;
            this.name = name;
            this.arguments = arguments;
        }

        public String getId() { return id; }
        public String getName() { return name; }
        public String getArguments() { return arguments; }
    }

    /** 对话补全结果：文本内容（可空）、工具调用列表（无工具调用时为空列表）与本次用量 Token（接口未返回时为 0）。 */
    public static class ChatResult {
        private final String content;
        private final List<ToolCall> toolCalls;
        private final int totalTokens;

        public ChatResult(String content, List<ToolCall> toolCalls) {
            this(content, toolCalls, 0);
        }

        public ChatResult(String content, List<ToolCall> toolCalls, int totalTokens) {
            this.content = content;
            this.toolCalls = toolCalls == null ? Collections.<ToolCall>emptyList() : toolCalls;
            this.totalTokens = Math.max(0, totalTokens);
        }

        public String getContent() { return content; }
        public List<ToolCall> getToolCalls() { return toolCalls; }
        public int getTotalTokens() { return totalTokens; }
    }
}
