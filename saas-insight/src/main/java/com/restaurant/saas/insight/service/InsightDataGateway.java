package com.restaurant.saas.insight.service;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * 跨服务经营数据聚合网关：按 UserContext 数据范围并行调用（顺序发起的只读 Feign）trade / member / marketing / product / org，
 * 组装 {@link InsightSnapshot}。
 * 容错策略：单个数据源失败不阻断整体——对应区块置空并写入 warnings，诊断规则自动跳过依赖该区块的规则，
 * 报告仍基于其余可用数据生成（部分降级）；门店名称失败仅回退为「门店#id」。
 */
@Component
public class InsightDataGateway {

    private static final Logger log = LoggerFactory.getLogger(InsightDataGateway.class);

    private final TradeFeignClient tradeFeignClient;
    private final MemberFeignClient memberFeignClient;
    private final MarketingFeignClient marketingFeignClient;
    private final ProductFeignClient productFeignClient;
    private final OrgFeignClient orgFeignClient;
    private final InsightProperties props;

    public InsightDataGateway(TradeFeignClient tradeFeignClient, MemberFeignClient memberFeignClient,
                              MarketingFeignClient marketingFeignClient, ProductFeignClient productFeignClient,
                              OrgFeignClient orgFeignClient, InsightProperties props) {
        this.tradeFeignClient = tradeFeignClient;
        this.memberFeignClient = memberFeignClient;
        this.marketingFeignClient = marketingFeignClient;
        this.productFeignClient = productFeignClient;
        this.orgFeignClient = orgFeignClient;
        this.props = props;
    }

    public static void restrictRanking(InsightApiDtos.TradeReport report, List<Long> allowed) {
        if (allowed == null || report.getStoreRanking() == null) return;
        report.setStoreRanking(report.getStoreRanking().stream()
                .filter(row -> row != null && allowed.contains(row.getStoreId()))
                .collect(java.util.stream.Collectors.toList()));
    }

    public InsightSnapshot load(UserContext ctx, InsightPeriod period) {
        InsightSnapshot s = new InsightSnapshot(period);
        Long tenantId = ctx.getTenantId();
        String scope = ctx.getDataScope() == null ? "" : ctx.getDataScope().trim().toUpperCase();
        boolean storeScope = "STORE".equals(scope) || "CUSTOM".equals(scope);
        Long brandId = "BRAND".equals(scope) ? ctx.getBrandId() : null;
        List<Long> storeIds = storeScope ? ctx.getStoreIds() : null;

        if (!"ALL".equals(scope) && brandId == null && (!storeScope || storeIds == null || storeIds.isEmpty())) {
            // 门店账号未绑定任何门店：范围内没有任何数据，直接返回零值快照（不发起跨服务调用）
            s.setTrade(zeroTrade(period));
            s.setMemberHealth(zeroHealth(period));
            s.setCouponEffect(zeroCoupon(period));
            s.setCatalog(new InsightApiDtos.ProductCatalog());
            return s;
        }

        String from = period.getFrom().toString();
        String to = period.getTo().toString();

        try {
            InsightApiDtos.TradeReport r = tradeFeignClient.insightReport(tenantId, from, to, scope, brandId, storeIds);
            if (storeScope && r != null) restrictRanking(r,storeIds);
            s.setTrade(r == null ? zeroTrade(period) : r);
        } catch (Exception e) {
            log.warn("[洞察] 交易指标获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("交易数据暂不可用（" + brief(e) + "）");
        }
        try {
            InsightApiDtos.MemberHealth h = memberFeignClient.insightHealth(tenantId, from, to, scope, brandId, storeIds,
                    props.getDormantDays());
            s.setMemberHealth(h == null ? zeroHealth(period) : h);
        } catch (Exception e) {
            log.warn("[洞察] 会员健康度获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("会员数据暂不可用（" + brief(e) + "）");
        }
        try {
            InsightApiDtos.CouponEffect c = marketingFeignClient.insightCouponEffect(tenantId, from, to, scope, brandId, storeIds);
            s.setCouponEffect(c == null ? zeroCoupon(period) : c);
        } catch (Exception e) {
            log.warn("[洞察] 券效果获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("营销数据暂不可用（" + brief(e) + "）");
        }
        try {
            InsightApiDtos.ProductCatalog cat = productFeignClient.insightCatalog(tenantId, storeIds);
            s.setCatalog(cat == null ? new InsightApiDtos.ProductCatalog() : cat);
        } catch (Exception e) {
            log.warn("[洞察] 商品目录获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("商品数据暂不可用（" + brief(e) + "）");
        }
        try {
            List<OrgStoreDTO> stores = orgFeignClient.listStores(storeIds, brandId);
            if (stores != null) {
                for (OrgStoreDTO st : stores) {
                    if (st == null || st.getId() == null || !tenantId.equals(st.getTenantId())) continue;
                    if (brandId != null && !brandId.equals(st.getBrandId())) continue;
                    if (storeScope && !storeIds.contains(st.getId())) continue;
                    if (st.getName() != null) s.getStoreNames().put(st.getId(), st.getName());
                }
            }
        } catch (Exception e) {
            // 门店名称仅用于展示，失败不影响指标；storeName() 会自动回退为 门店#id
            log.warn("[洞察] 门店名称获取失败 tenantId={}: {}", tenantId, e.getMessage());
        }
        return s;
    }

    private InsightApiDtos.TradeReport zeroTrade(InsightPeriod p) {
        InsightApiDtos.TradeReport t = new InsightApiDtos.TradeReport();
        applyPeriod(t.getCurrent(), p.getFrom().toString(), p.getTo().toString());
        applyPeriod(t.getPrevious(), p.getPrevFrom().toString(), p.getPrevTo().toString());
        return t;
    }

    private void applyPeriod(InsightApiDtos.PeriodOverview o, String from, String to) {
        o.setFrom(from);
        o.setTo(to);
        o.setPaidAmount(BigDecimal.ZERO.setScale(2));
        o.setAvgTicket(BigDecimal.ZERO.setScale(2));
        o.setPromoAmount(BigDecimal.ZERO.setScale(2));
        o.setRefundAmount(BigDecimal.ZERO.setScale(2));
    }

    private InsightApiDtos.MemberHealth zeroHealth(InsightPeriod p) {
        InsightApiDtos.MemberHealth h = new InsightApiDtos.MemberHealth();
        h.setFrom(p.getFrom().toString());
        h.setTo(p.getTo().toString());
        h.setDormantDays(props.getDormantDays());
        return h;
    }

    private InsightApiDtos.CouponEffect zeroCoupon(InsightPeriod p) {
        InsightApiDtos.CouponEffect cur = new InsightApiDtos.CouponEffect();
        cur.setFrom(p.getFrom().toString());
        cur.setTo(p.getTo().toString());
        InsightApiDtos.CouponEffect prev = new InsightApiDtos.CouponEffect();
        prev.setFrom(p.getPrevFrom().toString());
        prev.setTo(p.getPrevTo().toString());
        cur.setPrevious(prev);
        return cur;
    }

    private static String brief(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return "连接失败";
        }
        msg = msg.replaceAll("\\s+", " ").trim();
        return msg.length() > 80 ? msg.substring(0, 80) + "…" : msg;
    }
}
