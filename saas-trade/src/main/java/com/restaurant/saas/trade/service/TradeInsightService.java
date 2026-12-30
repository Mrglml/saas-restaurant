package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.entity.TradeOrderItem;
import com.restaurant.saas.trade.mapper.TradeOrderItemMapper;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 经营洞察 · 交易指标聚合（供 saas-insight 内部调用，只读）。
 * 口径：
 * <ul>
 *   <li>统计窗口按支付时间（paidTime）落在 [from 00:00, to+1 00:00) 归属；</li>
 *   <li>有效订单 = 已支付且未全额退款（status != REFUNDED）；部分退款按净额（实付 - 已退）计入营收，退款额单列；</li>
 *   <li>客单价 = 净营收 / 有效订单数；复购率 = 期内有效订单 >= 2 笔的会员数 / 期内有有效订单的会员数；</li>
 *   <li>营销让利 = 促销 + 券 + 积分抵扣（有效订单）；门店排行按净营收降序；热销商品按销售额降序取前 10；</li>
 *   <li>数据范围：ALL 全租户 / BRAND 按订单品牌 / STORE、CUSTOM 按订单门店；范围为空返回零值报表。</li>
 * </ul>
 * 与 {@link TradeStatsService} 相同：演示量级下按范围查出后在内存聚合，生产量级应改为 SQL GROUP BY / 预聚合表。
 */
@Service
public class TradeInsightService {

    private static final int MAX_RANGE_DAYS = 366;
    private static final int TOP_PRODUCT_LIMIT = 10;

    private final TradeOrderMapper orderMapper;
    private final TradeOrderItemMapper itemMapper;

    public TradeInsightService(TradeOrderMapper orderMapper, TradeOrderItemMapper itemMapper) {
        this.orderMapper = orderMapper;
        this.itemMapper = itemMapper;
    }

    public InsightApiDtos.TradeReport report(Long tenantId, String fromStr, String toStr,
                                             String dataScope, Long brandId, List<Long> storeIds) {
        if (tenantId == null) throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        LocalDate from = parseDate(fromStr, "from");
        LocalDate to = parseDate(toStr, "to");
        if (from.isAfter(to)) throw new BizException(ErrorCode.BAD_REQUEST, "from 不能晚于 to");
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days > MAX_RANGE_DAYS) throw new BizException(ErrorCode.BAD_REQUEST, "统计区间不能超过 " + MAX_RANGE_DAYS + " 天");

        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(days - 1);

        InsightApiDtos.TradeReport out = new InsightApiDtos.TradeReport();
        out.getCurrent().setFrom(from.toString());
        out.getCurrent().setTo(to.toString());
        out.getPrevious().setFrom(prevFrom.toString());
        out.getPrevious().setTo(prevTo.toString());

        String scope = dataScope == null ? "ALL" : dataScope.trim().toUpperCase();
        LambdaQueryWrapper<TradeOrder> qw = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getTenantId, tenantId)
                .ge(TradeOrder::getPaidTime, prevFrom.atStartOfDay())
                .lt(TradeOrder::getPaidTime, to.plusDays(1).atStartOfDay())
                .select(TradeOrder::getId, TradeOrder::getStoreId, TradeOrder::getBrandId, TradeOrder::getMemberId,
                        TradeOrder::getStatus, TradeOrder::getPromoAmount, TradeOrder::getCouponAmount, TradeOrder::getPointsAmount,
                        TradeOrder::getPaidAmount, TradeOrder::getRefundedAmount, TradeOrder::getPaidTime);
        if ("ALL".equals(scope)) {
            // 不限
        } else if ("BRAND".equals(scope)) {
            if (brandId == null) return out;
            qw.eq(TradeOrder::getBrandId, brandId);
            if (storeIds != null) {
                if (storeIds.isEmpty()) return out;
                qw.in(TradeOrder::getStoreId, storeIds);
            }
        } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (storeIds == null || storeIds.isEmpty()) return out;
            qw.in(TradeOrder::getStoreId, storeIds);
        } else {
            // 未知范围（如会员本人）不返回经营数据
            return out;
        }
        List<TradeOrder> orders = orderMapper.selectList(qw);

        LocalDateTime curStart = from.atStartOfDay();
        LocalDateTime curEnd = to.plusDays(1).atStartOfDay();
        LocalDateTime prevStart = prevFrom.atStartOfDay();
        Acc cur = new Acc();
        Acc prev = new Acc();
        for (TradeOrder o : orders) {
            LocalDateTime pt = o.getPaidTime();
            if (pt == null) continue;
            if (!pt.isBefore(prevStart) && pt.isBefore(curStart)) {
                prev.accept(o);
            } else if (!pt.isBefore(curStart) && pt.isBefore(curEnd)) {
                cur.accept(o);
            }
        }

        out.setCurrent(cur.toOverview(from, to));
        out.setPrevious(prev.toOverview(prevFrom, prevTo));

        // 按日趋势（当前周期，补齐无订单日期为 0，便于前端直接画折线）
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            InsightApiDtos.DailyPoint p = new InsightApiDtos.DailyPoint();
            p.setDate(d.toString());
            DayAcc da = cur.days.get(d);
            if (da != null) {
                p.setPaidAmount(scale(da.paid));
                p.setOrderCount(da.orderCount);
            }
            out.getDaily().add(p);
        }

        // 门店营收排行
        List<InsightApiDtos.StoreSales> ranking = new ArrayList<>();
        for (Map.Entry<Long, StoreAcc> e : cur.stores.entrySet()) {
            InsightApiDtos.StoreSales s = new InsightApiDtos.StoreSales();
            s.setStoreId(e.getKey());
            s.setPaidAmount(scale(e.getValue().paid));
            s.setOrderCount(e.getValue().orderCount);
            s.setPayingMembers(e.getValue().members.size());
            ranking.add(s);
        }
        ranking.sort(Comparator.comparing(InsightApiDtos.StoreSales::getPaidAmount).reversed()
                .thenComparing(InsightApiDtos.StoreSales::getStoreId));
        out.setStoreRanking(ranking);

        // 热销商品 + 动销商品数（有效订单的订单项）
        List<Long> effectiveOrderIds = new ArrayList<>(cur.effectiveOrderIds);
        if (!effectiveOrderIds.isEmpty()) {
            List<TradeOrderItem> items = itemMapper.selectList(new LambdaQueryWrapper<TradeOrderItem>()
                    .eq(TradeOrderItem::getTenantId, tenantId)
                    .in(TradeOrderItem::getOrderId, effectiveOrderIds)
                    .select(TradeOrderItem::getProductId, TradeOrderItem::getProductName,
                            TradeOrderItem::getQty, TradeOrderItem::getAmount));
            Map<Long, ProductAcc> byProduct = new LinkedHashMap<>();
            for (TradeOrderItem it : items) {
                if (it.getProductId() == null) continue;
                ProductAcc pa = byProduct.get(it.getProductId());
                if (pa == null) {
                    pa = new ProductAcc();
                    pa.productId = it.getProductId();
                    pa.name = it.getProductName();
                    byProduct.put(it.getProductId(), pa);
                }
                if (StringUtils.hasText(it.getProductName())) pa.name = it.getProductName();
                pa.qty += it.getQty() == null ? 0 : it.getQty();
                pa.amount = pa.amount.add(nz(it.getAmount()));
            }
            out.setSoldProductCount(byProduct.size());
            List<InsightApiDtos.ProductSales> rows = new ArrayList<>();
            for (ProductAcc pa : byProduct.values()) {
                InsightApiDtos.ProductSales ps = new InsightApiDtos.ProductSales();
                ps.setProductId(pa.productId);
                ps.setProductName(pa.name == null ? ("商品#" + pa.productId) : pa.name);
                ps.setQty(pa.qty);
                ps.setAmount(scale(pa.amount));
                rows.add(ps);
            }
            rows.sort(Comparator.comparing(InsightApiDtos.ProductSales::getAmount).reversed()
                    .thenComparing(InsightApiDtos.ProductSales::getProductId));
            if (rows.size() > TOP_PRODUCT_LIMIT) rows = new ArrayList<>(rows.subList(0, TOP_PRODUCT_LIMIT));
            out.setTopProducts(rows);
        }
        return out;
    }

    // ===================== 内部累加器 =====================

    private static final class Acc {
        BigDecimal paid = BigDecimal.ZERO;
        BigDecimal promo = BigDecimal.ZERO;
        BigDecimal refund = BigDecimal.ZERO;
        long orderCount;
        final Map<Long, Integer> memberOrders = new HashMap<>();
        final Map<Long, StoreAcc> stores = new LinkedHashMap<>();
        final Map<LocalDate, DayAcc> days = new HashMap<>();
        final Set<Long> effectiveOrderIds = new HashSet<>();

        void accept(TradeOrder o) {
            BigDecimal paidAmt = nz(o.getPaidAmount());
            String status = o.getStatus() == null ? "" : o.getStatus();
            if ("REFUNDED".equals(status)) {
                // 全额退款：不计入营收与订单数，退款额单列
                refund = refund.add(paidAmt);
                return;
            }
            BigDecimal refunded = nz(o.getRefundedAmount());
            BigDecimal net = paidAmt.subtract(refunded);
            if (net.signum() < 0) net = BigDecimal.ZERO;
            orderCount++;
            paid = paid.add(net);
            refund = refund.add(refunded);
            promo = promo.add(nz(o.getPromoAmount())).add(nz(o.getCouponAmount())).add(nz(o.getPointsAmount()));
            if (o.getId() != null) effectiveOrderIds.add(o.getId());
            if (o.getMemberId() != null) {
                memberOrders.merge(o.getMemberId(), 1, Integer::sum);
            }
            if (o.getStoreId() != null) {
                StoreAcc sa = stores.get(o.getStoreId());
                if (sa == null) {
                    sa = new StoreAcc();
                    stores.put(o.getStoreId(), sa);
                }
                sa.paid = sa.paid.add(net);
                sa.orderCount++;
                if (o.getMemberId() != null) sa.members.add(o.getMemberId());
            }
            if (o.getPaidTime() != null) {
                LocalDate d = o.getPaidTime().toLocalDate();
                DayAcc da = days.get(d);
                if (da == null) {
                    da = new DayAcc();
                    days.put(d, da);
                }
                da.paid = da.paid.add(net);
                da.orderCount++;
            }
        }

        InsightApiDtos.PeriodOverview toOverview(LocalDate from, LocalDate to) {
            InsightApiDtos.PeriodOverview vo = new InsightApiDtos.PeriodOverview();
            vo.setFrom(from.toString());
            vo.setTo(to.toString());
            vo.setPaidAmount(scale(paid));
            vo.setOrderCount(orderCount);
            vo.setAvgTicket(orderCount == 0 ? scale(BigDecimal.ZERO)
                    : paid.divide(BigDecimal.valueOf(orderCount), 2, RoundingMode.HALF_UP));
            vo.setPromoAmount(scale(promo));
            vo.setRefundAmount(scale(refund));
            int repeat = 0;
            for (Integer n : memberOrders.values()) {
                if (n != null && n >= 2) repeat++;
            }
            vo.setPayingMembers(memberOrders.size());
            vo.setRepeatBuyers(repeat);
            vo.setRepeatRate(memberOrders.isEmpty() ? 0.0
                    : BigDecimal.valueOf(repeat * 100.0 / memberOrders.size()).setScale(1, RoundingMode.HALF_UP).doubleValue() / 100.0);
            return vo;
        }
    }

    private static final class StoreAcc {
        BigDecimal paid = BigDecimal.ZERO;
        long orderCount;
        final Set<Long> members = new HashSet<>();
    }

    private static final class DayAcc {
        BigDecimal paid = BigDecimal.ZERO;
        long orderCount;
    }

    private static final class ProductAcc {
        Long productId;
        String name;
        long qty;
        BigDecimal amount = BigDecimal.ZERO;
    }

    private static LocalDate parseDate(String raw, String field) {
        if (!StringUtils.hasText(raw)) throw new BizException(ErrorCode.BAD_REQUEST, field + " 必填（yyyy-MM-dd）");
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception e) {
            throw new BizException(ErrorCode.BAD_REQUEST, field + " 格式应为 yyyy-MM-dd");
        }
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal scale(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }
}
