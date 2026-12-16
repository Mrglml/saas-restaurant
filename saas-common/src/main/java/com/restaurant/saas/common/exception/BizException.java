package com.restaurant.saas.common.exception;

import com.restaurant.saas.common.result.ErrorCode;

/** 业务异常：由全局异常处理器转为 R.fail。 */
public class BizException extends RuntimeException {
    private final int code;

    public BizException(ErrorCode ec) {
        super(ec.getMsg());
        this.code = ec.getCode();
    }

    public BizException(ErrorCode ec, String msg) {
        super(msg);
        this.code = ec.getCode();
    }

    public BizException(int code, String msg) {
        super(msg);
        this.code = code;
    }

    public int getCode() { return code; }
}
