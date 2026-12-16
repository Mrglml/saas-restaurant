package com.restaurant.saas.common.result;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** 分页结果：{total,list}。 */
public class PageResult<T> implements Serializable {
    private long total;
    private List<T> list = new ArrayList<>();

    public PageResult() {}
    public PageResult(long total, List<T> list) {
        this.total = total;
        this.list = list == null ? new ArrayList<>() : list;
    }
    public static <T> PageResult<T> of(long total, List<T> list) { return new PageResult<>(total, list); }

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public List<T> getList() { return list; }
    public void setList(List<T> list) { this.list = list == null ? new ArrayList<>() : list; }
}
