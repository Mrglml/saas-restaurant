package com.restaurant.saas.insight.service;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.insight.dto.InsightDtos;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 结构化经营诊断报告组装 + 内置规则报告的确定性文案。
 * 报告中的所有数字均来自各服务返回的快照（或基于快照的确定性计算），不经过大模型；
 * 大模型路径下模型只负责把同一份结构化数据转述成自然语言，因此「报告数字」与「页面指标」始终一致。
 */
@Component
public class InsightReportBuilder {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public InsightDtos.ReportVO build(UserContext ctx, InsightSnapshot s, InsightDiagnosis d) {
        InsightPeriod p = s.getPeriod();
        InsightDtos.ReportVO r = new InsightDtos.ReportVO();
        r.setPeriodKey(p.getKey());
        r.setPeriodLabel(p.getLabel());
        r.setFrom(p.getFrom().toString());
        r.setTo(p.getTo().toString());
        r.setPreviousFrom(p.getPrevFrom().toString());
        r.setPreviousTo(p.getPrevTo().toString());
        r.setScopeLabel(scopeLabel(ctx, s));
        r.setGeneratedAt(LocalDateTime.now().format(DT));

        if (s.hasTrade()) {
            r.setOverview(toOverview(s.getTrade(), p));
            r.setStoreRanking(toRanking(s.getTrade(), r.getOverview(), s));
        }
        if (s.getMemberHealth() != null) {
            InsightApiDtos.MemberHealth m = s.getMemberHealth();
            InsightDtos.MemberHealthVO vo = new InsightDtos.MemberHealthVO();
            vo.setTotalMembers(m.getTotalMembers());
            vo.setNewMembers(m.getNewMembers());
            vo.setDormantMembers(m.getDormantMembers());
            vo.setNeverPurchasedMembers(m.getNeverPurchasedMembers());
            vo.setDormantRatePct(InsightFmt.round1(m.getDormantRate() * 100));
            vo.setDormantDays(m.getDormantDays());
            r.setMemberHealth(vo);
        }
        if (s.getCouponEffect() != null) {
            InsightApiDtos.CouponEffect c = s.getCouponEffect();
            InsightDtos.CouponEffectVO vo = new InsightDtos.CouponEffectVO();
            vo.setGranted(c.getGranted());
            vo.setUsed(c.getUsed());
            vo.setUnused(c.getUnused());
            vo.setExpired(c.getExpired());
            vo.setUsedRatePct(InsightFmt.round1(c.getUsedRate() * 100));
            InsightApiDtos.CouponEffect prev = c.getPrevious();
            if (prev != null) {
                vo.setPrevGranted(prev.getGranted());
                vo.setPrevUsed(prev.getUsed());
                vo.setPrevUsedRatePct(InsightFmt.round1(prev.getUsedRate() * 100));
                vo.setUsedRateChangePct(InsightFmt.round1((c.getUsedRate() - prev.getUsedRate()) * 100));
            }
            r.setCouponEffect(vo);
        }
        if (s.getCatalog() != null) {
            InsightApiDtos.ProductCatalog cat = s.getCatalog();
            InsightDtos.ProductInsightVO vo = new InsightDtos.ProductInsightVO();
            vo.setOnSaleProductCount(cat.getOnSaleProductCount());
            long sold = s.hasTrade() ? s.getTrade().getSoldProductCount() : 0;
            vo.setSoldProductCount(sold);
            vo.setSellThroughRatePct(cat.getOnSaleProductCount() <= 0 ? 0.0
                    : InsightFmt.round1(sold * 100.0 / cat.getOnSaleProductCount()));
            if (s.hasTrade()) {
                for (InsightApiDtos.ProductSales ps : s.getTrade().getTopProducts()) {
                    InsightDtos.ProductSalesVO pv = new InsightDtos.ProductSalesVO();
                    pv.setProductId(ps.getProductId());
                    pv.setProductName(ps.getProductName());
                    pv.setQty(ps.getQty());
                    pv.setAmount(ps.getAmount());
                    vo.getTopProducts().add(pv);
                }
            }
            r.setProductInsight(vo);
        }
        r.getAnomalies().addAll(d.getAnomalies());
        r.getActions().addAll(d.getActions());
        r.getHighlights().addAll(d.getHighlights());
        r.getDataWarnings().addAll(s.getWarnings());
        return r;
    }

    private InsightDtos.OverviewVO toOverview(InsightApiDtos.TradeReport t, InsightPeriod p) {
        InsightApiDtos.PeriodOverview cur = t.getCurrent();
        InsightApiDtos.PeriodOverview prev = t.getPrevious();
        InsightDtos.OverviewVO o = new InsightDtos.OverviewVO();
        o.setFrom(p.getFrom().toString());
        o.setTo(p.getTo().toString());
        o.setPreviousFrom(p.getPrevFrom().toString());
        o.setPreviousTo(p.getPrevTo().toString());
        o.setPaidAmount(cur.getPaidAmount());
        o.setOrderCount(cur.getOrderCount());
        o.setAvgTicket(cur.getAvgTicket());
        o.setPromoAmount(cur.getPromoAmount());
        o.setRefundAmount(cur.getRefundAmount());
        o.setPayingMembers(cur.getPayingMembers());
        o.setRepeatBuyers(cur.getRepeatBuyers());
        o.setRepeatRatePct(InsightFmt.round1(cur.getRepeatRate() * 100));
        o.setRevenueChangePct(InsightFmt.changePct(cur.getPaidAmount(), prev.getPaidAmount()));
        o.setOrderChangePct(InsightFmt.changePct(java.math.BigDecimal.valueOf(cur.getOrderCount()),
                java.math.BigDecimal.valueOf(prev.getOrderCount())));
        o.setAvgTicketChangePct(InsightFmt.changePct(cur.getAvgTicket(), prev.getAvgTicket()));
        o.setRepeatRateChangePct(InsightFmt.round1((cur.getRepeatRate() - prev.getRepeatRate()) * 100));
        for (InsightApiDtos.DailyPoint dp : t.getDaily()) {
            InsightDtos.DailyPointVO dv = new InsightDtos.DailyPointVO();
            dv.setDate(dp.getDate());
            dv.setPaidAmount(dp.getPaidAmount());
            dv.setOrderCount(dp.getOrderCount());
            o.getDailyTrend().add(dv);
        }
        return o;
    }

    private List<InsightDtos.StoreRankVO> toRanking(InsightApiDtos.TradeReport t, InsightDtos.OverviewVO o, InsightSnapshot s) {
        List<InsightDtos.StoreRankVO> list = new ArrayList<>();
        double total = o == null || o.getPaidAmount() == null ? 0.0 : o.getPaidAmount().doubleValue();
        int rank = 1;
        for (InsightApiDtos.StoreSales s1 : t.getStoreRanking()) {
            InsightDtos.StoreRankVO vo = new InsightDtos.StoreRankVO();
            vo.setRank(rank++);
            vo.setStoreId(s1.getStoreId());
            vo.setStoreName(s.storeName(s1.getStoreId()));
            vo.setPaidAmount(s1.getPaidAmount());
            vo.setOrderCount(s1.getOrderCount());
            vo.setPayingMembers(s1.getPayingMembers());
            double amt = s1.getPaidAmount() == null ? 0.0 : s1.getPaidAmount().doubleValue();
            vo.setSharePct(total > 0 ? InsightFmt.round1(amt * 100.0 / total) : 0.0);
            list.add(vo);
        }
        return list;
    }

    private String scopeLabel(UserContext ctx, InsightSnapshot s) {
        String scope = ctx.getDataScope() == null ? "ALL" : ctx.getDataScope();
        if ("ALL".equals(scope)) return "全部门店";
        if ("BRAND".equals(scope)) return "品牌#" + (ctx.getBrandId() == null ? "-" : ctx.getBrandId());
        if ("STORE".equals(scope) || "CUSTOM".equals(scope)) {
            if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return "门店：未绑定门店";
            List<String> names = new ArrayList<>();
            for (Long id : ctx.getStoreIds()) names.add(s.storeName(id));
            return "门店 " + String.join("、", names);
        }
        return "本账号范围";
    }

    // ===================== 内置规则报告文案（确定性） =====================

    public String narrative(InsightDtos.ReportVO r) {
        StringBuilder sb = new StringBuilder();
        sb.append("【").append(r.getPeriodLabel()).append("经营诊断 · ").append(r.getScopeLabel()).append("】")
                .append(r.getFrom()).append(" ~ ").append(r.getTo()).append("\n");
        InsightDtos.OverviewVO o = r.getOverview();
        if (o == null) {
            sb.append("交易数据暂不可用，无法给出营收与订单结论");
            if (!r.getDataWarnings().isEmpty()) sb.append("（").append(String.join("；", r.getDataWarnings())).append("）");
            sb.append("，请稍后重试。");
            return sb.toString();
        }
        if (r.getAnomalies().isEmpty()) {
            sb.append("核心结论：本期经营整体平稳，未触发异常阈值。\n");
        } else {
            InsightDtos.AnomalyVO top = r.getAnomalies().get(0);
            sb.append("核心结论：本期最需要关注「").append(top.getTitle()).append("」——").append(top.getEvidence()).append("。\n");
        }
        sb.append("关键指标：净营收 ").append(InsightFmt.money(o.getPaidAmount()))
                .append("（环比 ").append(InsightFmt.signedPct(o.getRevenueChangePct())).append("）；有效订单 ")
                .append(o.getOrderCount()).append(" 笔（环比 ").append(InsightFmt.signedPct(o.getOrderChangePct())).append("）；客单价 ")
                .append(InsightFmt.money(o.getAvgTicket())).append("（环比 ").append(InsightFmt.signedPct(o.getAvgTicketChangePct())).append("）");
        if (o.getPayingMembers() > 0) {
            sb.append("；会员复购率 ").append(InsightFmt.pctValue(o.getRepeatRatePct())).append("（").append(o.getRepeatBuyers())
                    .append("/").append(o.getPayingMembers()).append("，环比 ").append(InsightFmt.signedPt(o.getRepeatRateChangePct())).append("）");
        }
        InsightDtos.CouponEffectVO c = r.getCouponEffect();
        if (c != null && c.getGranted() > 0) {
            sb.append("；券核销率 ").append(InsightFmt.pctValue(c.getUsedRatePct())).append("（").append(c.getUsed())
                    .append("/").append(c.getGranted()).append("）");
        }
        InsightDtos.MemberHealthVO m = r.getMemberHealth();
        if (m != null && m.getTotalMembers() > 0) {
            sb.append("；沉睡会员 ").append(m.getDormantMembers()).append(" 人（沉睡率 ")
                    .append(InsightFmt.pctValue(m.getDormantRatePct())).append("）");
        }
        sb.append("。\n");
        if (!r.getHighlights().isEmpty()) {
            sb.append("亮点：").append(String.join("；", r.getHighlights())).append("。\n");
        }
        if (!r.getAnomalies().isEmpty()) {
            sb.append("主要问题：\n");
            int i = 1;
            for (InsightDtos.AnomalyVO a : r.getAnomalies()) {
                sb.append(i++).append(". [").append(levelText(a.getLevel())).append("] ").append(a.getTitle())
                        .append("：").append(a.getEvidence()).append("。\n");
            }
        }
        if (!r.getActions().isEmpty()) {
            sb.append("建议动作：\n");
            int i = 1;
            for (InsightDtos.ActionVO a : r.getActions()) {
                sb.append(i++).append(". ").append(a.getTitle());
                if (a.isExecutable()) sb.append("（可一键转交营销 Agent 执行）");
                sb.append("：").append(a.getDetail() == null ? "" : a.getDetail()).append("。\n");
            }
        }
        if (!r.getDataWarnings().isEmpty()) {
            sb.append("数据说明：").append(String.join("；", r.getDataWarnings())).append("。\n");
        }
        String text = sb.toString().trim();
        return text.length() > 1600 ? text.substring(0, 1600) + "…" : text;
    }

    private static String levelText(String level) {
        if ("HIGH".equals(level)) return "高";
        if ("MEDIUM".equals(level)) return "中";
        if ("LOW".equals(level)) return "低";
        if ("INFO".equals(level)) return "提示";
        return level == null ? "" : level;
    }
}
