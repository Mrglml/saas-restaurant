package com.restaurant.saas.common.result;

/** 错误码（与 docs/08-技术规格书.md §6 一致）。 */
public enum ErrorCode {
    SUCCESS(0, "成功", 200),
    BAD_REQUEST(40001, "参数或规则值非法", 400),
    UNAUTHORIZED(40101, "未登录或凭证无效", 401),
    TOKEN_EXPIRED(40102, "登录已过期", 401),
    FORBIDDEN(40301, "无权限或超出数据范围", 403),
    NOT_FOUND(40401, "资源不存在", 404),
    STOCK_NOT_ENOUGH(40901, "库存不足", 409),
    IDEMPOTENT_CONFLICT(40902, "幂等键冲突", 409),
    PAY_AMOUNT_MISMATCH(40903, "支付金额不符", 409),
    STATE_CHANGED(40904, "状态已变化", 409),
    COUPON_UNAVAILABLE(40905, "优惠券不可用", 409),
    POINTS_NOT_ENOUGH(40906, "积分不足", 409),
    PRODUCT_NOT_SALEABLE(40907, "商品不可售", 409),
    ACTIVITY_NOT_IN_TIME(40908, "活动未开始或已结束", 409),
    IDEMPOTENT_PROCESSING(40909, "相同请求处理中", 409),
    GROUP_BUY_FULL_OR_EXPIRED(40910, "拼团已满或已过期", 409),
    COUPON_LIMIT_EXCEEDED(40911, "超过每人限领", 409),
    RATE_LIMITED(42901, "请求过于频繁", 429),
    INTERNAL_ERROR(50000, "系统异常", 500),
    SERVICE_BUSY(50301, "系统繁忙，请稍后重试", 503);

    private final int code;
    private final String msg;
    private final int httpStatus;

    ErrorCode(int code, String msg, int httpStatus) {
        this.code = code;
        this.msg = msg;
        this.httpStatus = httpStatus;
    }

    public int getCode() { return code; }
    public String getMsg() { return msg; }
    public int getHttpStatus() { return httpStatus; }
}
