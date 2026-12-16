package com.restaurant.saas.infra.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("infra_oper_log")
public class InfraOperLog {
    @TableId(type = IdType.AUTO)
    private Long id;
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
    private LocalDateTime createdAt;
}
