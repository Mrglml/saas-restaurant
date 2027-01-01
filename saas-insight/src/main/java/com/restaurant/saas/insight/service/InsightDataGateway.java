package com.restaurant.saas.insight.service;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.api.marketing.MarketingFeignClient;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.org.OrgFeignClient;
import com.restaurant.saas.api.org.OrgStoreDTO;
import com.restaurant.saas.api.product.ProductFeignClient;
import com.restaurant.saas.api.supply.SupplyFeignClient;
import com.restaurant.saas.api.trade.TradeFeignClient;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.framework.security.PermissionMatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.concurrent.*;
import com.restaurant.saas.common.context.TraceIdHolder;
import java.util.List;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;

/**
 * 跨服务经营数据聚合网关：按 UserContext 数据范围并行调用只读接口 trade / member / marketing / product / org，
 * 组装 {@link InsightSnapshot}。
 * 容错策略：单个数据源失败不阻断整体——对应区块置空并写入 warnings，诊断规则自动跳过依赖该区块的规则，
 * 报告仍基于其余可用数据生成（部分降级）；门店名称失败仅回退为「门店#id」。
 */
@Component
public class InsightDataGateway {
    private final ThreadPoolExecutor readers=new ThreadPoolExecutor(8,8,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32),r->{
                Thread t=new Thread(r,"insight-reader");
                t.setDaemon(true);
                return t;
            });

    @javax.annotation.PreDestroy
    public void shutdown(){readers.shutdownNow();}

    private <T> Future<T> submit(Callable<T> call) {
        String trace=TraceIdHolder.get();
        try {
            return readers.submit(()->{
                try {
                    if(trace!=null) {
                        TraceIdHolder.set(trace);
                        org.slf4j.MDC.put("traceId",trace);
                    }
                    T value=call.call();
                    if(value==null)throw new IllegalStateException("数据源未返回结果");
                    return value;
                } finally {
                    TraceIdHolder.clear();
                    org.slf4j.MDC.remove("traceId");
                }
            });
        } catch(RejectedExecutionException busy) {
            CompletableFuture<T> failed=new CompletableFuture<>();
            failed.completeExceptionally(busy);
            return failed;
        }
    }

    private static <T> T read(Future<T> source,long deadline) throws Exception {
        try {
            return source.get(Math.max(0L,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            if(!source.isDone())source.cancel(true);
        }
    }


    private static final Logger log = LoggerFactory.getLogger(InsightDataGateway.class);

    private final TradeFeignClient tradeFeignClient;
    private final MemberFeignClient memberFeignClient;
    private final MarketingFeignClient marketingFeignClient;
    private final ProductFeignClient productFeignClient;
    private final OrgFeignClient orgFeignClient;
    private final SupplyFeignClient supply;
    private final InsightProperties props;

    public InsightDataGateway(TradeFeignClient tradeFeignClient, MemberFeignClient memberFeignClient,
                              MarketingFeignClient marketingFeignClient, ProductFeignClient productFeignClient,
                              OrgFeignClient orgFeignClient, SupplyFeignClient supply, InsightProperties props) {
        this.supply = supply;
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

        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(3500);
        Future<InsightApiDtos.TradeReport> sales=submit(()->tradeFeignClient.insightReport(tenantId, from, to, scope, brandId, storeIds));
        Future<InsightApiDtos.MemberHealth> health=submit(()->memberFeignClient.insightHealth(tenantId, from, to, scope, brandId, storeIds,
                    props.getDormantDays()));
        Future<InsightApiDtos.CouponEffect> coupons=submit(()->marketingFeignClient.insightCouponEffect(tenantId, from, to, scope, brandId, storeIds));
        Future<InsightApiDtos.ProductCatalog> catalog=submit(()->productFeignClient.insightCatalog(tenantId, storeIds));
        Future<List<OrgStoreDTO>> storesTask=submit(()->orgFeignClient.listStores(storeIds, brandId));
        try {
            InsightApiDtos.TradeReport r = read(sales,deadline);
            if (storeScope && r != null) restrictRanking(r,storeIds);
            s.setTrade(r == null ? zeroTrade(period) : r);
        } catch (Exception e) {
            log.warn("[洞察] 交易指标获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("交易数据暂不可用（" + brief(e) + "）");
        }
        try {
            InsightApiDtos.MemberHealth h = read(health,deadline);
            s.setMemberHealth(h == null ? zeroHealth(period) : h);
        } catch (Exception e) {
            log.warn("[洞察] 会员健康度获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("会员数据暂不可用（" + brief(e) + "）");
        }
        try {
            InsightApiDtos.CouponEffect c = read(coupons,deadline);
            s.setCouponEffect(c == null ? zeroCoupon(period) : c);
        } catch (Exception e) {
            log.warn("[洞察] 券效果获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("营销数据暂不可用（" + brief(e) + "）");
        }
        try {
            InsightApiDtos.ProductCatalog cat = read(catalog,deadline);
            s.setCatalog(cat == null ? new InsightApiDtos.ProductCatalog() : cat);
        } catch (Exception e) {
            log.warn("[洞察] 商品目录获取失败 tenantId={} period={}: {}", tenantId, period.getKey(), e.getMessage());
            s.addWarning("商品数据暂不可用（" + brief(e) + "）");
        }
        try {
            List<OrgStoreDTO> stores = read(storesTask,deadline);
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

    /**
     * 老板问答只取需要的三类汇总。先校验所选门店，按订单品牌快照和门店交集查询。
     * 会员和券按注册归属统计，下游不支持品牌与门店交集时不以整品牌数字代替。
     * 数据缺失保留 null，不能让模型把取数失败当作零生意。
     */
    public InsightSnapshot loadForOwner(UserContext ctx, InsightPeriod period, Long selected) {
        String scope = ctx.getDataScope();
        Long tenant = ctx.getTenantId();
        Long brand = "BRAND".equals(scope) ? ctx.getBrandId() : null;
        List<Long> ids = "STORE".equals(scope) || "CUSTOM".equals(scope) ? ctx.getStoreIds() : null;
        if (tenant == null || (!"ALL".equals(scope) && brand == null && (ids == null || ids.isEmpty()))) {
            throw new BizException(ErrorCode.FORBIDDEN, "未授权经营范围");
        }

        InsightSnapshot s = new InsightSnapshot(period);
        if (selected != null) {
            if (ids != null && !ids.contains(selected)) throw new BizException(ErrorCode.FORBIDDEN, "无此门店经营权限");
            ids = Collections.singletonList(selected);
            List<OrgStoreDTO> stores = orgFeignClient.listStores(ids, brand);
            if (stores == null) throw new BizException(ErrorCode.SERVICE_BUSY, "门店范围暂不可用");
            for (OrgStoreDTO store : stores) {
                if (selected.equals(store.getId()) && tenant.equals(store.getTenantId())
                        && (brand == null || brand.equals(store.getBrandId()))) {
                    s.getStoreNames().put(selected, store.getName());
                }
            }
            if (!s.getStoreNames().containsKey(selected)) throw new BizException(ErrorCode.FORBIDDEN, "无此门店经营权限");
            if (brand == null) scope = "STORE";
        }
        String from = period.getFrom().toString(), to = period.getTo().toString();
        final String authorizedScope=scope;
        final List<Long> stores=ids==null?null:new java.util.ArrayList<>(ids);
        boolean restricted=brand!=null && selected!=null;
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(3500);
        Future<InsightApiDtos.TradeReport> sales=submit(()->tradeFeignClient.insightReport(tenant,from,to,authorizedScope,brand,stores));
        Future<InsightApiDtos.MemberHealth> health=restricted?null:submit(()->memberFeignClient.insightHealth(
                tenant,from,to,authorizedScope,brand,stores,props.getDormantDays()));
        Future<InsightApiDtos.CouponEffect> coupons=restricted?null:submit(()->marketingFeignClient.insightCouponEffect(
                tenant,from,to,authorizedScope,brand,stores));
        try {
            s.setTrade(read(sales,deadline));
            if(stores!=null)restrictRanking(s.getTrade(),stores);
        } catch(Exception ex) {
            s.addWarning("交易数据暂不可用");
            log.warn("老板问答交易汇总不可用 tenant={}",tenant);
        }
        if(restricted)return s;
        try {s.setMemberHealth(read(health,deadline));}
        catch(Exception ex){s.addWarning("会员数据暂不可用");}
        try {s.setCouponEffect(read(coupons,deadline));}
        catch(Exception ex){s.addWarning("营销数据暂不可用");}
        return s;
    }

    /** 单店已由 loadForOwner 校验。库存权限与管理端供应链保持一致。 */
    public List<String> restock(UserContext c, Long store, InsightSnapshot snapshot) {
        if (!PermissionMatcher.has(c.getPermissions(), "product:store:list")
                || !PermissionMatcher.has(c.getPermissions(), "product:store:write"))
            return Collections.singletonList("当前账号无权查询原料库存，无法给出采购数量。");
        if (store == null || !snapshot.getStoreNames().containsKey(store))
            return Collections.singletonList("请在顶部选择具体门店后再问，不能跨门店合并估算采购。");
        try {
            List<String> result = supply.restock(c.getTenantId(),store);
            if (result != null && !result.isEmpty()) return result;
        } catch (RuntimeException ex) {
            log.warn("单店补货试算暂不可用 tenant={}", c.getTenantId());
        }
        return Collections.singletonList("当前库存数据未取到，不能估算采购量。");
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
