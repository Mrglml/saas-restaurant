package com.restaurant.saas.api.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import feign.FeignException;

/** Feign 调用异常归一：尽量还原远端 BizException 的 code/msg，否则按 50301 处理。 */
public final class FeignErrorUtil {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FeignErrorUtil() {}

    public static BizException toBiz(Throwable t) {
        if (t instanceof BizException) return (BizException) t;
        if (t instanceof FeignException) {
            FeignException fe = (FeignException) t;
            String body = fe.contentUTF8();
            if (body != null && body.startsWith("{")) {
                try {
                    JsonNode node = MAPPER.readTree(body);
                    if (node.has("code")) {
                        int code = node.get("code").asInt();
                        String msg = node.path("msg").asText(ErrorCode.SERVICE_BUSY.getMsg());
                        return new BizException(code, msg);
                    }
                } catch (Exception ignore) {
                    // fallthrough
                }
            }
        }
        return new BizException(ErrorCode.SERVICE_BUSY, "依赖服务不可用，请稍后重试");
    }
}
