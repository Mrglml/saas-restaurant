package com.restaurant.saas.common.enums;

/** 字符串枚举统一接口：code 用于序列化/前端，desc 用于展示。 */
public interface StringEnum {
    String getCode();
    String getDesc();
}
