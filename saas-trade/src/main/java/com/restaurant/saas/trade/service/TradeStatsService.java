package com.restaurant.saas.trade.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.trade.dto.TradeDtos;
import com.restaurant.saas.trade.entity.TradeOrder;
import com.restaurant.saas.trade.mapper.TradeOrderMapper;
import org.springframework.stereotype.Service;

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
 * 演示环境订单量小，直接按范围查出后在内存聚合；生产量级应改为 SQL GROUP BY + 预聚合表（TODO M3）。
 */
@Service
public class TradeStatsService {

    private static final String[] STATUS_ORDER = {"CREATED", "PAID", "COMPLETED", "REFUNDING", "REFUNDED", "CLOSED"};
    private static final String[] TYPE_ORDER = {"NORMAL", "SECKILL", "GROUP_BUY"};
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("MM-dd");

    private final TradeOrderMapper orderMapper;

    public TradeStatsService(TradeOrderMapper orderMapper) {
        this.orderMapper = orderMapper;
    }

    public TradeDtos.OrderStatsVO stats(UserContext ctx) {
        TradeDtos.OrderStatsVO vo = new TradeDtos.OrderStatsVO();
        LambdaQueryWrapper<TradeOrder> qw = new LambdaQueryWrapper<TradeOrder>()
                .eq(TradeOrder::getTenantId, ctx.getTenantId())
                .select(TradeOrder::getId, TradeOrder::getStoreId, TradeOrder::getOrderType, TradeOrder::getStatus,
                        TradeOrder::getPromoAmount, TradeOrder::getCouponAmount, TradeOrder::getPointsAmount,
                        TradeOrder::getPayableAmount, TradeOrder::getPaidAmount, TradeOrder::getPaidTime,
                        TradeOrder::getCreatedAt);
        String scope = ctx.getDataScope();
        if ("ALL".equals(scope)) {
            // 不限
        } else if ("BRAND".equals(scope)) {
            if (ctx.getBrandId() == null) return empty(vo);
            qw.eq(TradeOrder::getBrandId, ctx.getBrandId());
        } else if ("STORE".equals(scope)) {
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
        BigDecimal paidAmount = BigDecimal.ZERO, todayPaidAmount = BigDecimal.ZERO, promoAmount = BigDecimal.ZERO;

        for (TradeOrder o : orders) {
            total++;
            String status = o.getStatus() == null ? "CREATED" : o.getStatus();
            BigDecimal paid = nz(o.getPaidAmount());
            BigDecimal payable = nz(o.getPayableAmount());
            boolean isPaid = o.getPaidTime() != null;

            TradeDtos.StatusStatVO st = byStatus.computeIfAbsent(status, k -> {
                TradeDtos.StatusStatVO x = new TradeDtos.StatusStatVO();
                x.setStatus(k);
                x.setAmount(BigDecimal.ZERO);
                return x;
            });
            st.setCount(st.getCount() + 1);
            st.setAmount(st.getAmount().add(isPaid ? paid : BigDecimal.ZERO));

            String type = o.getOrderType() == null ? "NORMAL" : o.getOrderType();
            TradeDtos.TypeStatVO tt = byType.computeIfAbsent(type, k -> {
                TradeDtos.TypeStatVO x = new TradeDtos.TypeStatVO();
                x.setOrderType(k);
                x.setAmount(BigDecimal.ZERO);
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
            if ("REFUNDED".equals(status)) {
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
        vo.setRefundAmount(scale(sumRefunded(orders)));
        vo.setAvgTicket(paidOrders > 0 ? paidAmount.divide(BigDecimal.valueOf(paidOrders), 2, RoundingMode.HALF_UP) : scale(BigDecimal.ZERO));
        vo.setByStatus(new ArrayList<>(byStatus.values()));
        vo.setByType(new ArrayList<>(byType.values()));
        vo.setDaily(new ArrayList<>(daily.values()));
        vo.setTopStores(topStores);
        return vo;
    }

    private BigDecimal sumRefunded(List<TradeOrder> orders) {
        BigDecimal sum = BigDecimal.ZERO;
        for (TradeOrder o : orders) {
            if ("REFUNDED".equals(o.getStatus())) sum = sum.add(nz(o.getPaidAmount()));
        }
        return sum;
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
}
