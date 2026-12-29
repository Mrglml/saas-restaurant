package com.restaurant.saas.trade.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** C 端扫码点餐接口出入参（/api/c/**，网关放行、接口内校验 C 会话令牌）。 */
public class CustomerDtos {

    @Data
    public static class ScanReq {
        private String token;
    }

    @Data
    public static class MemberInfo {
        private Long id;
        private String phoneMask;
        private String name;
        private Integer tierNo;
        private Integer growth;
        private Integer points;
        private BigDecimal balance;
    }

    /** 扫码结果 + 当前会话信息（storeName/tableNo 等用于 H5 头部展示）。 */
    @Data
    public static class SessionVO {
        private Boolean memberLoginEnabled;
        private Boolean demoLogin;
        private Boolean mockPayEnabled;
        private Long tenantId;
        private Long storeId;
        private String storeName;
        private String storeAddress;
        private Long tableId;
        private String tableNo;
        private String tableName;
        private Integer capacity;
        private String sessionToken;
        private Long expiresIn;
        private Long memberId;
        private MemberInfo member;
    }

    @Data
    public static class MemberLoginReq {
        private String phone;
        private String code;
        private String name;
    }

    @Data
    public static class CalculateReq {
        private List<TradeDtos.OrderItemReq> items = new ArrayList<>();
        private Long couponInstanceId;
        private Integer usePoints;
    }

    @Data
    public static class OrderCreateReq {
        private List<TradeDtos.OrderItemReq> items = new ArrayList<>();
        private Long couponInstanceId;
        private Integer usePoints;
        private String calcHash;
        private String remark;
        private Integer guestCount;
    }
}
