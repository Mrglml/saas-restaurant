package com.restaurant.saas.api.infra;

import lombok.Data;

/** 审计日志写入 DTO（auth / gateway 通过内部接口写入 saas-infra）。 */
public class InfraLogDtos {

    @Data
    public static class LoginLogDTO {
        private Long tenantId;
        private Long userId;
        private String username;
        /** 1=成功 0=失败 */
        private Integer success;
        private String failReason;
        private String ip;
        private String ua;
    }

    @Data
    public static class OperLogDTO {
        private Long tenantId;
        private Long userId;
        private String module;
        private String action;
        private String method;
        private String uri;
        private String requestSummary;
        private Integer responseCode;
        private Integer costMs;
        private String traceId;
        private String ip;
    }
}
