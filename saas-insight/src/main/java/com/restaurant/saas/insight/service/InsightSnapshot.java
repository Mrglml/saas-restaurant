package com.restaurant.saas.insight.service;

import com.restaurant.saas.api.insight.InsightApiDtos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次分析所需的全量数据快照：交易 / 会员 / 营销 / 商品四个域 + 门店名称。
 * 任一数据源失败时对应区块为 null，失败原因记入 warnings；其余区块照常可用（部分降级）。
 */
public class InsightSnapshot {

    private final InsightPeriod period;
    private InsightApiDtos.TradeReport trade;
    private InsightApiDtos.MemberHealth memberHealth;
    private InsightApiDtos.CouponEffect couponEffect;
    private InsightApiDtos.ProductCatalog catalog;
    private final Map<Long, String> storeNames = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();

    public InsightSnapshot(InsightPeriod period) {
        this.period = period;
    }

    public InsightPeriod getPeriod() { return period; }
    public InsightApiDtos.TradeReport getTrade() { return trade; }
    public void setTrade(InsightApiDtos.TradeReport trade) { this.trade = trade; }
    public InsightApiDtos.MemberHealth getMemberHealth() { return memberHealth; }
    public void setMemberHealth(InsightApiDtos.MemberHealth memberHealth) { this.memberHealth = memberHealth; }
    public InsightApiDtos.CouponEffect getCouponEffect() { return couponEffect; }
    public void setCouponEffect(InsightApiDtos.CouponEffect couponEffect) { this.couponEffect = couponEffect; }
    public InsightApiDtos.ProductCatalog getCatalog() { return catalog; }
    public void setCatalog(InsightApiDtos.ProductCatalog catalog) { this.catalog = catalog; }
    public Map<Long, String> getStoreNames() { return storeNames; }
    public List<String> getWarnings() { return warnings; }

    public void addWarning(String warning) {
        if (warning != null && !warnings.contains(warning)) warnings.add(warning);
    }

    /** 门店名称（缺失时回退为 门店#id，保证报告与工具结果永远有可读名称）。 */
    public String storeName(Long storeId) {
        if (storeId == null) return "未知门店";
        String name = storeNames.get(storeId);
        return name == null || name.trim().isEmpty() ? ("门店#" + storeId) : name;
    }

    /** 当前是否拿到了交易核心数据（无法拿到时无法给出营收/订单结论）。 */
    public boolean hasTrade() {
        return trade != null && trade.getCurrent() != null;
    }
}
