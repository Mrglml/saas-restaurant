package com.restaurant.saas.common.result;

import com.restaurant.saas.common.context.TraceIdHolder;
import java.io.Serializable;

/** 统一响应体：{code,msg,data,traceId}。 */
public class R<T> implements Serializable {
    private int code;
    private String msg;
    private T data;
    private String traceId;

    public R() {}
    public R(int code, String msg, T data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
        this.traceId = TraceIdHolder.get();
    }

    public static <T> R<T> ok() { return new R<>(0, "ok", null); }
    public static <T> R<T> ok(T data) { return new R<>(0, "ok", data); }
    public static <T> R<T> fail(ErrorCode ec) { return new R<>(ec.getCode(), ec.getMsg(), null); }
    public static <T> R<T> fail(ErrorCode ec, String msg) { return new R<>(ec.getCode(), msg == null ? ec.getMsg() : msg, null); }
    public static <T> R<T> fail(int code, String msg) { return new R<>(code, msg, null); }

    public int getCode() { return code; }
    public void setCode(int code) { this.code = code; }
    public String getMsg() { return msg; }
    public void setMsg(String msg) { this.msg = msg; }
    public T getData() { return data; }
    public void setData(T data) { this.data = data; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
}
