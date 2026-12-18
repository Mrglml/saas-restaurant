package com.restaurant.saas.gateway.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 操作日志请求体脱敏摘要：把写请求的请求体压缩成单行审计摘要，写入 {@code infra_oper_log.request_summary}（列宽 1024）。
 * <ul>
 *   <li>JSON：递归脱敏，敏感字段（口令/令牌/密钥/签名/验证码）整体替换为 {@code ***}；手机号保留前 3 后 4；
 *       证件号/银行卡号保留首 3 尾 2；超长字符串（>100）与超长数组（>10 项）截断并标注；</li>
 *   <li>表单（application/x-www-form-urlencoded）：按字段名脱敏，保留其余键值；</li>
 *   <li>二进制/文件流（multipart、octet-stream、图片/音视频/PDF/ZIP）：不读原文，只记录字节数；</li>
 *   <li>非法 JSON / 纯文本：不保留原文（避免泄露），只记录字节数；</li>
 *   <li>最终摘要不超过 1024 字符，超出截断并以 {@code ...} 结尾。</li>
 * </ul>
 */
final class OperLogBodyMasker {

    static final int MAX_SUMMARY_LEN = 1024;
    /** content-length 超过该阈值时不读取请求体，仅记录大小。 */
    static final int MAX_BODY_BYTES = 8192;
    static final String MASK = "***";
    private static final int MAX_STRING_LEN = 100;
    private static final int MAX_ARRAY_ITEMS = 10;
    private static final int MAX_DEPTH = 6;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private static final Set<String> SENSITIVE_PARTS = new HashSet<>(Arrays.asList(
            "password", "passwd", "pwd", "secret", "token", "authorization", "credential",
            "signature", "privatekey", "apikey", "accesskey", "captcha", "verifycode", "smscode"));
    private static final Set<String> SENSITIVE_EXACT = new HashSet<>(Arrays.asList("sign", "auth", "ticket", "key"));
    private static final Set<String> PHONE_PARTS = new HashSet<>(Arrays.asList("phone", "mobile", "tel"));
    private static final Set<String> ID_PARTS = new HashSet<>(Arrays.asList(
            "idcard", "idno", "idnumber", "cardno", "bankcard", "identity", "certno"));
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");
    private static final Pattern ID_CARD = Pattern.compile("^\\d{15}(\\d{2}[0-9Xx])?$|^\\d{17}[0-9Xx]$");

    private OperLogBodyMasker() {
    }

    /**
     * 生成请求摘要：{@code METHOD uri | body: <脱敏摘要>}；body 为空时只返回前缀。
     */
    static String summarize(String prefix, String contentType, String body, int bodyBytes) {
        if (body == null || body.isEmpty()) return cut(prefix);
        String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        String part;
        if (looksBinary(ct)) {
            part = "[二进制请求体 " + bodyBytes + "B]";
        } else if (ct.contains("x-www-form-urlencoded")) {
            part = maskForm(body);
        } else {
            String trimmed = body.trim();
            boolean jsonLike = trimmed.startsWith("{") || trimmed.startsWith("[");
            if (ct.contains("json") || (ct.isEmpty() || ct.contains("text")) && jsonLike) {
                part = maskJson(trimmed, bodyBytes);
            } else {
                part = "[文本请求体 " + bodyBytes + "B]";
            }
        }
        return cut(prefix + " | body: " + part);
    }

    /** 请求体过大（content-length 超过阈值）时不读取原文，只记录大小。 */
    static String tooLarge(String prefix, long contentLength) {
        return cut(prefix + " | body: [过大 " + contentLength + "B]");
    }

    /** 二进制/文件流请求体不读取，只记录大小或流标记。 */
    static String binary(String prefix, long contentLength) {
        return cut(prefix + " | body: [二进制请求体 " + (contentLength > 0 ? contentLength + "B" : "流") + "]");
    }

    static boolean looksBinary(String contentType) {
        if (contentType == null) return false;
        String ct = contentType.toLowerCase(Locale.ROOT);
        return ct.contains("multipart/") || ct.contains("octet-stream")
                || ct.startsWith("image/") || ct.startsWith("video/") || ct.startsWith("audio/")
                || ct.contains("pdf") || ct.contains("zip");
    }

    // ===================== JSON 脱敏 =====================

    private static String maskJson(String json, int bodyBytes) {
        try {
            JsonNode root = MAPPER.readTree(json);
            if (root == null || root.isMissingNode()) return "[非法JSON请求体 " + bodyBytes + "B]";
            return MAPPER.writeValueAsString(maskNode(null, root, 0));
        } catch (Exception e) {
            // 非法 JSON 可能夹带口令原文，只记大小不回显内容
            return "[非法JSON请求体 " + bodyBytes + "B]";
        }
    }

    private static JsonNode maskNode(String key, JsonNode node, int depth) {
        if (node == null || node.isNull()) return NODES.nullNode();
        if (depth > MAX_DEPTH) return TextNode.valueOf("[嵌套过深]");
        if (node.isObject()) {
            ObjectNode out = NODES.objectNode();
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                out.set(e.getKey(), maskNode(e.getKey(), e.getValue(), depth + 1));
            }
            return out;
        }
        if (node.isArray()) {
            ArrayNode out = NODES.arrayNode();
            int n = node.size();
            int keep = Math.min(n, MAX_ARRAY_ITEMS);
            for (int i = 0; i < keep; i++) out.add(maskNode(key, node.get(i), depth + 1));
            if (n > MAX_ARRAY_ITEMS) out.add(TextNode.valueOf("...(共" + n + "项)"));
            return out;
        }
        return maskScalar(key, node);
    }

    private static JsonNode maskScalar(String key, JsonNode node) {
        String k = normalize(key);
        String text = node.isTextual() || node.isNumber() ? node.asText() : null;
        if (!k.isEmpty()) {
            if (isSensitiveKey(k)) return TextNode.valueOf(MASK);
            if (containsAny(k, PHONE_PARTS) && text != null) return TextNode.valueOf(maskPhone(text));
            if (containsAny(k, ID_PARTS) && text != null) return TextNode.valueOf(maskId(text));
        }
        if (node.isTextual()) {
            String s = node.textValue();
            if (k.isEmpty() && PHONE.matcher(s).matches()) return TextNode.valueOf(maskPhone(s));
            return s.length() > MAX_STRING_LEN ? TextNode.valueOf(s.substring(0, MAX_STRING_LEN) + "...") : node;
        }
        if (node.isNumber()) {
            String s = node.asText();
            return s.length() > 40 ? TextNode.valueOf(s.substring(0, 40) + "...") : node;
        }
        return node;
    }

    // ===================== 表单脱敏 =====================

    private static String maskForm(String body) {
        String[] pairs = body.split("&");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pairs.length; i++) {
            if (i > 0) sb.append('&');
            String pair = pairs[i];
            int eq = pair.indexOf('=');
            if (eq < 0) {
                sb.append(pair);
                continue;
            }
            String rawKey = pair.substring(0, eq);
            String key = normalize(decode(rawKey));
            String val = decode(pair.substring(eq + 1));
            String outVal;
            if (isSensitiveKey(key)) {
                outVal = MASK;
            } else if (containsAny(key, PHONE_PARTS)) {
                outVal = maskPhone(val);
            } else if (containsAny(key, ID_PARTS)) {
                outVal = maskId(val);
            } else {
                outVal = val.length() > MAX_STRING_LEN ? val.substring(0, MAX_STRING_LEN) + "..." : val;
            }
            sb.append(rawKey).append('=').append(outVal);
        }
        return sb.toString();
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return s;
        }
    }

    // ===================== 脱敏规则 =====================

    private static String normalize(String key) {
        if (key == null) return "";
        return key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
    }

    private static boolean isSensitiveKey(String k) {
        return SENSITIVE_EXACT.contains(k) || containsAny(k, SENSITIVE_PARTS);
    }

    private static boolean containsAny(String k, Set<String> parts) {
        for (String p : parts) {
            if (k.contains(p)) return true;
        }
        return false;
    }

    /** 手机号：11 位手机保留前 3 后 4（138****8000）；其他号码仅保留前 2 后 2；过短直接 ***。 */
    static String maskPhone(String raw) {
        if (raw == null) return MASK;
        String s = raw.trim();
        if (s.isEmpty()) return MASK;
        if (PHONE.matcher(s).matches()) return s.substring(0, 3) + "****" + s.substring(7);
        if (s.length() >= 6) return s.substring(0, 2) + "****" + s.substring(s.length() - 2);
        return MASK;
    }

    /** 证件号/银行卡号：保留首 3 尾 2，其余打码；非标准长度整体 ***。 */
    static String maskId(String raw) {
        if (raw == null) return MASK;
        String s = raw.trim();
        if (ID_CARD.matcher(s).matches()) return s.substring(0, 3) + "******" + s.substring(s.length() - 2);
        return MASK;
    }

    static String cut(String s) {
        if (s == null) return "";
        if (s.length() <= MAX_SUMMARY_LEN) return s;
        return s.substring(0, MAX_SUMMARY_LEN - 3) + "...";
    }
}
