package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 订单统计（数据报表用）：严格按 UserContext 数据范围收敛（ALL/BRAND/STORE/member）。
 * 演示环境订单量小，直接按范围查出后在内存聚合；生产量级应改为 SQL GROUP BY + 预聚合表。
 */
@Service
public class TradeStatsService {

    private static final String[] STATUS_ORDER = {"CREATED", "PAID", "COMPLETED", "REFUNDING", "REFUNDED", "CLOSED"};
    private static final String[] TYPE_ORDER = {"NORMAL", "SECKILL", "GROUP_BUY", "DINE_IN"};
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");

    private final TradeOrderMapper orderMapper;

    private final NamedParameterJdbcTemplate jdbc;

    public TradeStatsService(TradeOrderMapper orderMapper, NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.orderMapper = orderMapper;
    }

    public TradeDtos.OrderStatsVO stats(UserContext ctx) {
        TradeDtos.OrderStatsVO vo = new TradeDtos.OrderStatsVO();
        LambdaQueryWrapper<TradeOrder> qw = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getTenantId, ctx.getTenantId())
                .select(TradeOrder::getId, TradeOrder::getStoreId, TradeOrder::getOrderType, TradeOrder::getStatus,
                        TradeOrder::getPromoAmount, TradeOrder::getCouponAmount, TradeOrder::getPointsAmount,
                        TradeOrder::getPayableAmount, TradeOrder::getPaidAmount, TradeOrder::getRefundedAmount, TradeOrder::getPaidTime,
                        TradeOrder::getCreatedAt);
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) {
            // 不限
        } else if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() == null) return empty(vo);
            qw.eq(TradeOrder::getBrandId, ctx.getBrandId());
        } else if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return empty(vo);
            qw.in(TradeOrder::getStoreId, ctx.getStoreIds());
        } else {
            if (ctx.getUserId() == null) return empty(vo);
            qw.eq(TradeOrder::getMemberId, ctx.getUserId());
        }
        List<TradeOrder> orders = orderMapper.selectList(qw);

        LocalDate today = LocalDate.now();
        LocalDate from = today.minusDays(6);
        Map<String, TradeDtos.StatusStatVO> byStatus = new LinkedHashMap<>();
        for (String s : STATUS_ORDER) {
            TradeDtos.StatusStatVO st = new TradeDtos.StatusStatVO();
            st.setStatus(s);
            st.setCount(0L);
            st.setAmount(BigDecimal.ZERO);
            byStatus.put(s, st);
        }
        Map<String, TradeDtos.TypeStatVO> byType = new LinkedHashMap<>();
        for (String t : TYPE_ORDER) {
            TradeDtos.TypeStatVO tt = new TradeDtos.TypeStatVO();
            tt.setOrderType(t);
            tt.setCount(0L);
            tt.setAmount(BigDecimal.ZERO);
            byType.put(t, tt);
        }
        Map<String, TradeDtos.DailyStatVO> daily = new LinkedHashMap<>();
        for (LocalDate d = from; !d.isAfter(today); d = d.plusDays(1)) {
            TradeDtos.DailyStatVO dv = new TradeDtos.DailyStatVO();
            dv.setDate(d.format(DAY_FMT));
            dv.setOrderCount(0L);
            dv.setPaidAmount(BigDecimal.ZERO);
            daily.put(d.toString(), dv);
        }
        Map<Long, TradeDtos.StoreStatVO> byStore = new LinkedHashMap<>();

        long total = 0, todayOrders = 0, paidOrders = 0, refundOrders = 0;
        BigDecimal refundAmount = BigDecimal.ZERO;
        BigDecimal paidAmount = BigDecimal.ZERO, todayPaidAmount = BigDecimal.ZERO, promoAmount = BigDecimal.ZERO;

        for (TradeOrder o : orders) {
            total++;
            String status = o.getStatus() == null ? "CREATED" : o.getStatus();
            BigDecimal paid = nz(o.getPaidAmount());
            BigDecimal returned = "REFUNDED".equals(status) ? paid : nz(o.getRefundedAmount());
            boolean isPaid = o.getPaidTime() != null;

            TradeDtos.StatusStatVO st = byStatus.computeIfAbsent(status, k -> {
                TradeDtos.StatusStatVO x = new TradeDtos.StatusStatVO();
                x.setStatus(k);
                x.setAmount(BigDecimal.ZERO);
                x.setCount(0L);
                return x;
            });
            st.setCount(st.getCount() + 1);
            st.setAmount(st.getAmount().add(isPaid ? paid : BigDecimal.ZERO));

            String type = o.getOrderType() == null ? "NORMAL" : o.getOrderType();
            TradeDtos.TypeStatVO tt = byType.computeIfAbsent(type, k -> {
                TradeDtos.TypeStatVO x = new TradeDtos.TypeStatVO();
                x.setOrderType(k);
                x.setAmount(BigDecimal.ZERO);
                x.setCount(0L);
                return x;
            });
            tt.setCount(tt.getCount() + 1);
            tt.setAmount(tt.getAmount().add(isPaid ? paid : BigDecimal.ZERO));

            if (o.getCreatedAt() != null && o.getCreatedAt().toLocalDate().equals(today)) todayOrders++;
            if (isPaid) {
                paidOrders++;
                paidAmount = paidAmount.add(paid);
                // 营销让利 = 促销 + 券 + 积分抵扣（仅已支付订单）
                promoAmount = promoAmount.add(nz(o.getPromoAmount())).add(nz(o.getCouponAmount())).add(nz(o.getPointsAmount()));
                LocalDateTime pt = o.getPaidTime();
                if (pt.toLocalDate().equals(today)) todayPaidAmount = todayPaidAmount.add(paid);
                String key = pt.toLocalDate().toString();
                TradeDtos.DailyStatVO dv = daily.get(key);
                if (dv != null) {
                    dv.setPaidAmount(dv.getPaidAmount().add(paid));
                }
                if (o.getStoreId() != null) {
                    TradeDtos.StoreStatVO sv = byStore.computeIfAbsent(o.getStoreId(), k -> {
                        TradeDtos.StoreStatVO x = new TradeDtos.StoreStatVO();
                        x.setStoreId(k);
                        x.setOrderCount(0L);
                        x.setPaidAmount(BigDecimal.ZERO);
                        return x;
                    });
                    sv.setOrderCount(sv.getOrderCount() + 1);
                    sv.setPaidAmount(sv.getPaidAmount().add(paid));
                }
            }
            if (returned.signum() > 0) {
                refundAmount = refundAmount.add(returned);
                refundOrders++;
            }
            if (o.getCreatedAt() != null) {
                String key = o.getCreatedAt().toLocalDate().toString();
                TradeDtos.DailyStatVO dv = daily.get(key);
                if (dv != null) dv.setOrderCount(dv.getOrderCount() + 1);
            }
        }

        List<TradeDtos.StoreStatVO> topStores = new ArrayList<>(byStore.values());
        topStores.sort((a, b) -> b.getPaidAmount().compareTo(a.getPaidAmount()));
        if (topStores.size() > 5) topStores = new ArrayList<>(topStores.subList(0, 5));

        vo.setTotalOrders(total);
        vo.setTodayOrders(todayOrders);
        vo.setPaidOrders(paidOrders);
        vo.setRefundOrders(refundOrders);
        vo.setPaidAmount(scale(paidAmount));
        vo.setTodayPaidAmount(scale(todayPaidAmount));
        vo.setPromoAmount(scale(promoAmount));
        vo.setRefundAmount(scale(refundAmount));
        vo.setAvgTicket(paidOrders > 0 ? paidAmount.divide(BigDecimal.valueOf(paidOrders), 2, RoundingMode.HALF_UP) : scale(BigDecimal.ZERO));
        vo.setByStatus(new ArrayList<>(byStatus.values()));
        vo.setByType(new ArrayList<>(byType.values()));
        vo.setDaily(new ArrayList<>(daily.values()));
        vo.setTopStores(topStores);
        return vo;
    }

    private TradeDtos.OrderStatsVO empty(TradeDtos.OrderStatsVO vo) {
        vo.setTotalOrders(0L);
        vo.setTodayOrders(0L);
        vo.setPaidOrders(0L);
        vo.setRefundOrders(0L);
        vo.setPaidAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        vo.setTodayPaidAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        vo.setPromoAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        vo.setRefundAmount(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        vo.setAvgTicket(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        vo.setByStatus(new ArrayList<>());
        vo.setByType(new ArrayList<>());
        vo.setDaily(new ArrayList<>());
        vo.setTopStores(new ArrayList<>());
        return vo;
    }

    private BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private BigDecimal scale(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }

    /** 将整单净收按原价金额占比分摊。历史无成本快照时不估算毛利。 */
    public List<java.util.Map<String,Object>> productSales(UserContext ctx, int days) {
        if (days < 1 || days > 90) throw new BizException(ErrorCode.BAD_REQUEST, "统计周期为1至90天");
        java.util.Map<String,Object> args = new java.util.HashMap<>();
        args.put("tenant", ctx.getTenantId());
        args.put("from", LocalDate.now().minusDays(days-1L).atStartOfDay());
        args.put("to", LocalDate.now().plusDays(1).atStartOfDay());
        String scope = ctx.getDataScope();
        String filter = "";
        if ("BRAND".equals(scope) && ctx.getBrandId() != null) {
            filter = " AND o.brand_id=:brand";
            args.put("brand", ctx.getBrandId());
        } else if (("STORE".equals(scope) || "CUSTOM".equals(scope)) && !ctx.getStoreIds().isEmpty()) {
            filter = " AND o.store_id IN (:stores)";
            args.put("stores", ctx.getStoreIds());
        } else if (!"ALL".equals(scope)) {
            return new ArrayList<>();
        }
        String cost = "CASE WHEN COUNT(i.cost_price)=COUNT(*) THEN SUM(i.qty*i.cost_price) END";
        String sql = "SELECT i.product_id AS productId, MAX(i.product_name) AS name, SUM(i.qty) AS qty,"
                + " COUNT(DISTINCT o.id) AS orders, SUM(i.amount) AS gross,"
                + " ROUND(SUM(IF(o.total_amount>0,i.amount*GREATEST(o.paid_amount-o.refunded_amount,0)/o.total_amount,0)),2) AS net,"
                + ("ALL".equals(scope) ? cost : "NULL") + " AS cost"
                + " FROM trade_order o JOIN trade_order_item i ON i.tenant_id=o.tenant_id AND i.order_id=o.id"
                + " WHERE o.tenant_id=:tenant AND o.paid_time>=:from AND o.paid_time<:to"
                + " AND i.is_gift=0 AND o.status<>'REFUNDED'" + filter
                + " GROUP BY i.product_id ORDER BY qty DESC, i.product_id LIMIT 100";
        return jdbc.queryForList(sql, args);
    }
}
