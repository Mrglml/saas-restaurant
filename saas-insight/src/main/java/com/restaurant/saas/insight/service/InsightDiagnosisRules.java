package com.restaurant.saas.insight.service;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.insight.dto.InsightDtos;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/**
 * 经营诊断规则引擎：用「可配置阈值 + 真实指标」判定异常（不用大模型拍脑袋），并输出带证据的诊断与行动建议。
 * 规则清单（阈值见 {@link InsightProperties.Rules}）：
 * <ol>
 *   <li>REVENUE_DROP：营收环比下滑（环比 ≤ 阈值，默认 -10%）；</li>
 *   <li>REPEAT_LOW / REPEAT_DROP：复购率低于基准（默认 25%，样本 ≥ 5 位消费会员）或环比下滑（默认 ≥ 3pct）；</li>
 *   <li>CHURN_HIGH：沉睡会员占比偏高（默认 ≥ 20%），其中「给沉睡会员发召回券」是唯一可一键转交营销 Agent 执行的动作；</li>
 *   <li>COUPON_LOW：券核销率偏低（发放 ≥ 5 张且核销率 &lt; 15%）；</li>
 *   <li>SLOW_MOVING：商品动销率偏低（在售 ≥ 5 个且动销率 &lt; 50%）；</li>
 *   <li>STORE_GAP：门店营收差距偏大（最低门店营收不足最高门店的 50%）；</li>
 *   <li>NO_SALES_DATA：期内无有效支付订单。</li>
 * </ol>
 * 每个数据区块缺失（对应服务不可用）时自动跳过依赖它的规则，不影响其余规则。
 */
@Component
public class InsightDiagnosisRules {

    private final InsightProperties props;

    public InsightDiagnosisRules(InsightProperties props) {
        this.props = props;
    }

    public InsightDiagnosis diagnose(InsightSnapshot s) {
        InsightDiagnosis d = new InsightDiagnosis();
        InsightProperties.Rules r = props.getRules();
        InsightApiDtos.TradeReport t = s.getTrade();
        InsightApiDtos.MemberHealth m = s.getMemberHealth();
        InsightApiDtos.CouponEffect c = s.getCouponEffect();
        InsightApiDtos.ProductCatalog cat = s.getCatalog();

        if (t != null && t.getCurrent() != null && t.getPrevious() != null) {
            diagnoseTrade(s, t, d, r);
            // 期内无有效订单时已给出 NO_SALES_DATA 并提前返回，不再用「动销率」二次误判
            if (cat != null && t.getCurrent().getOrderCount() > 0) diagnoseProduct(t, cat, d, r);
        }
        if (m != null) diagnoseMember(m, d, r);
        if (c != null) diagnoseCoupon(c, d, r);
        return d;
    }

    // ===================== 交易规则 =====================

    private void diagnoseTrade(InsightSnapshot s, InsightApiDtos.TradeReport t, InsightDiagnosis d, InsightProperties.Rules r) {
        InsightApiDtos.PeriodOverview cur = t.getCurrent();
        InsightApiDtos.PeriodOverview prev = t.getPrevious();
        double revChange = InsightFmt.changePct(cur.getPaidAmount(), prev.getPaidAmount());

        // 1) 营收环比下滑
        if (prev.getPaidAmount() != null && prev.getPaidAmount().signum() > 0 && revChange <= r.getRevenueDropPctMax()) {
            String level = revChange <= r.getRevenueDropPctMax() * 2 ? "HIGH" : "MEDIUM";
            add(d, "REVENUE_DROP", level, "营收环比下滑",
                    "本期净营收 " + InsightFmt.money(cur.getPaidAmount()) + "，上期 " + InsightFmt.money(prev.getPaidAmount())
                            + "，环比 " + InsightFmt.signedPct(revChange),
                    "先拆解下滑来源：对照门店营收排行与热销商品，确认是订单数（客流）还是客单价拖累，再对下滑门店做专项复盘",
                    "复盘营收下滑原因", "对比订单数/客单价变化与门店排行，定位下滑主因后再决定动作", false, null);
        } else if (prev.getPaidAmount() != null && prev.getPaidAmount().signum() > 0 && revChange >= 10.0) {
            d.getHighlights().add("营收环比增长 " + InsightFmt.signedPct(revChange) + "（本期 " + InsightFmt.money(cur.getPaidAmount()) + "）");
        }

        // 2) 复购率偏低 / 环比下滑
        if (cur.getPayingMembers() >= r.getMinSamplePayingMembers()) {
            double curRepeatPct = InsightFmt.round1(cur.getRepeatRate() * 100);
            double prevRepeatPct = InsightFmt.round1(prev.getRepeatRate() * 100);
            boolean prevEnough = prev.getPayingMembers() >= r.getMinSamplePayingMembers();
            double repeatDropPt = InsightFmt.round1(prevRepeatPct - curRepeatPct);
            String sample = cur.getPayingMembers() + " 位消费会员中复购（≥2 笔）" + cur.getRepeatBuyers() + " 人";
            if (curRepeatPct < r.getRepeatRateMin() * 100) {
                add(d, "REPEAT_LOW", "MEDIUM", "会员复购率偏低",
                        "期内" + sample + "，复购率 " + InsightFmt.pctValue(curRepeatPct) + "，低于基准 "
                                + InsightFmt.pct(r.getRepeatRateMin()),
                        "对仅消费 1 次的会员推第二单激励（复购券/积分翻倍），同时检查首单体验与会员权益感知",
                        "设计复购激励", "面向仅消费 1 次的会员推出第二单券或积分翻倍，观察 4 周复购率变化", false, null);
            } else if (prevEnough && repeatDropPt >= r.getRepeatRateDropPct()) {
                String level = repeatDropPt >= r.getRepeatRateDropPct() * 2 ? "HIGH" : "MEDIUM";
                add(d, "REPEAT_DROP", level, "会员复购率环比下滑",
                        "期内复购率 " + InsightFmt.pctValue(curRepeatPct) + "（" + sample + "），上期 "
                                + InsightFmt.pctValue(prevRepeatPct) + "（" + prev.getPayingMembers() + " 位消费会员），环比 "
                                + InsightFmt.signedPt(-repeatDropPt),
                        "复购下滑通常滞后于体验或权益变化：回看近两期活动与券投放是否只拉新未留存，对老客补一轮复购激励",
                        "设计复购激励", "对仅消费 1 次的会员推第二单券，并对上一期活跃会员做回访/权益提醒", false, null);
            } else if (prevEnough && repeatDropPt < 0) {
                d.getHighlights().add("会员复购率 " + InsightFmt.pctValue(curRepeatPct) + "，环比 "
                        + InsightFmt.signedPt(-repeatDropPt));
            }
        }

        // 支付原额 = 净营收 + 退款；避免小额单笔退款引起频繁误报。
        BigDecimal refunded = cur.getRefundAmount();
        if (refunded != null && refunded.compareTo(BigDecimal.valueOf(50)) >= 0 && cur.getPaidAmount()!=null) {
            double share = refunded.doubleValue()/refunded.add(cur.getPaidAmount()).doubleValue();
            if (share >= 0.10) {
                add(d,"REFUND_PRESSURE",share>=0.25?"HIGH":"MEDIUM","退款占比较高",
                        "退款 "+InsightFmt.money(refunded)+"，占原支付金额 "+InsightFmt.pct(share)+"（预警线 10%，退款至少 50 元）",
                        "按门店和退款原因逐笔核对，区分退菜、缺货与重复下单，再确定改善措施",
                        null,null,false,null);
            }
        }
        if (cur.getOrderCount()>=10 && prev.getOrderCount()>=10 && prev.getAvgTicket()!=null
                && prev.getAvgTicket().signum()>0 && cur.getAvgTicket()!=null) {
            double ticketChange=InsightFmt.changePct(cur.getAvgTicket(),prev.getAvgTicket());
            if(ticketChange<=-15) {
                add(d,"TICKET_DROP","MEDIUM","客单价下滑",
                        "本期 "+InsightFmt.money(cur.getAvgTicket())+"，上期 "+InsightFmt.money(prev.getAvgTicket())
                                +"，变化 "+InsightFmt.signedPct(ticketChange)+"（两期均至少 10 单，降幅至少 15%）",
                        "核对套餐占比、折扣和退款变化，可先在单店测试搭配销售并跟踪客单价",
                        null,null,false,null);
            }
        }

        // 3) 期内无有效支付订单
        if (cur.getOrderCount() == 0) {
            add(d, "NO_SALES_DATA", "INFO", "期内暂无有效支付订单",
                    "统计周期内有效订单 0 笔（不含已全额退款订单）",
                    "确认统计周期是否正确；若周期内确实无成交，检查营业状态、活动投放与门店可见性",
                    null, null, false, null);
            return;
        }

        // 4) 门店营收差距
        List<InsightApiDtos.StoreSales> ranking = t.getStoreRanking();
        if (ranking != null && ranking.size() >= 2) {
            InsightApiDtos.StoreSales top = ranking.get(0);
            InsightApiDtos.StoreSales bottom = ranking.get(ranking.size() - 1);
            BigDecimal topAmt = top.getPaidAmount() == null ? BigDecimal.ZERO : top.getPaidAmount();
            BigDecimal bottomAmt = bottom.getPaidAmount() == null ? BigDecimal.ZERO : bottom.getPaidAmount();
            if (topAmt.signum() > 0) {
                double ratio = bottomAmt.doubleValue() / topAmt.doubleValue();
                if (ratio < r.getStoreGapMinRatio()) {
                    add(d, "STORE_GAP", "MEDIUM", "门店营收差距偏大",
                            "最高 " + s.storeName(top.getStoreId()) + " " + InsightFmt.money(topAmt) + "，最低 "
                                    + s.storeName(bottom.getStoreId()) + " " + InsightFmt.money(bottomAmt) + "（仅为最高门店的 "
                                    + InsightFmt.pct(ratio) + "）",
                            "对低效门店复盘客流、排班与活动执行，先复制高营收门店可迁移的做法（热销商品结构、会员召回执行）",
                            "低效门店专项复盘", "对比高低门店的订单数/客单价/热销商品差异，输出可复制的改进清单", false, null);
                }
            }
        }
    }

    // ===================== 商品规则 =====================

    private void diagnoseProduct(InsightApiDtos.TradeReport t, InsightApiDtos.ProductCatalog cat,
                                 InsightDiagnosis d, InsightProperties.Rules r) {
        long onSale = cat.getOnSaleProductCount();
        if (onSale < r.getMinOnSaleProducts()) return;
        long sold = t.getSoldProductCount();
        double sellThrough = sold * 1.0 / onSale;
        String evidence = "在售商品 " + onSale + " 个，期内有销售 " + sold + " 个，动销率 " + InsightFmt.pct(sellThrough)
                + "，低于基准 " + InsightFmt.pct(r.getProductSellThroughMin());
        if (sellThrough < r.getProductSellThroughMin()) {
            String level = sellThrough < r.getProductSellThroughMin() / 2 ? "MEDIUM" : "LOW";
            add(d, "SLOW_MOVING", level, "商品动销率偏低", evidence,
                    "对滞销商品做组合套餐或限时折扣清理库存，连续两期无销量的考虑下架，把资源和流量集中到热销商品",
                    "清理滞销商品", "挑出滞销商品做组合套餐/限时折扣，连续两期无销量则下架", false, null);
        } else {
            d.getHighlights().add("商品动销率 " + InsightFmt.pct(sellThrough) + "（在售 " + onSale + " 个，期内有销售 " + sold + " 个）");
        }
    }

    // ===================== 会员规则 =====================

    private void diagnoseMember(InsightApiDtos.MemberHealth m, InsightDiagnosis d, InsightProperties.Rules r) {
        if (m.getTotalMembers() <= 0) return;
        if (m.getDormantMembers() >= 1 && m.getDormantRate() >= r.getDormantRateMin()) {
            double ratePct = InsightFmt.round1(m.getDormantRate() * 100);
            String level = m.getDormantRate() >= Math.min(0.5, r.getDormantRateMin() * 2) ? "HIGH" : "MEDIUM";
            add(d, "CHURN_HIGH", level, "沉睡会员占比偏高",
                    "会员总数 " + m.getTotalMembers() + " 人，其中 " + m.getDormantMembers() + " 人超过 " + m.getDormantDays()
                            + " 天未到店（沉睡率 " + InsightFmt.pctValue(ratePct) + "，预警线 "
                            + InsightFmt.pct(r.getDormantRateMin()) + "），另有 " + m.getNeverPurchasedMembers() + " 人从未消费",
                    "优先召回沉睡会员：定向发券 + 低成本触达（短信/企微），先小范围验证核销率再放量",
                    "给沉睡会员发满50减10召回券",
                    "目标：超过 " + m.getDormantDays() + " 天未到店会员；券面：满50减10；周期：明天起持续 7 天；"
                            + "执行：转交营销 Agent 自动完成建分群→建券模板→定向发券→执行→回报",
                    true, "给沉睡会员发一张满50减10的券，明天开始持续7天，执行并告诉我结果");
        } else if (m.getDormantMembers() == 0 && m.getTotalMembers() > 0) {
            d.getHighlights().add("暂无超过 " + m.getDormantDays() + " 天未到店的沉睡会员");
        }
    }

    // ===================== 券规则 =====================

    private void diagnoseCoupon(InsightApiDtos.CouponEffect c, InsightDiagnosis d, InsightProperties.Rules r) {
        if (c.getGranted() < r.getMinGrantedForCoupon()) return;
        double usedRate = c.getUsedRate();
        String prevPart = "";
        if (c.getPrevious() != null && c.getPrevious().getGranted() >= r.getMinGrantedForCoupon()) {
            prevPart = "，上期 " + InsightFmt.pct(c.getPrevious().getUsedRate());
        }
        if (usedRate < r.getCouponUsedRateMin()) {
            add(d, "COUPON_LOW", "MEDIUM", "券核销率偏低",
                    "期内发放 " + c.getGranted() + " 张、核销 " + c.getUsed() + " 张，核销率 " + InsightFmt.pct(usedRate)
                            + "，低于基准 " + InsightFmt.pct(r.getCouponUsedRateMin()) + prevPart
                            + "；未使用 " + c.getUnused() + " 张、已过期 " + c.getExpired() + " 张",
                    "缩短券有效期、降低使用门槛或把泛发改为定向发放（高意向会员），减少「发了不用」的无效让利",
                    "优化券规则", "缩短有效期 / 降低门槛 / 改为定向发放，对比下一周期核销率", false, null);
        } else {
            d.getHighlights().add("券核销率 " + InsightFmt.pct(usedRate) + "（发放 " + c.getGranted() + " 张，核销 " + c.getUsed() + " 张）");
        }
    }

    // ===================== 组装辅助 =====================

    private void add(InsightDiagnosis d, String code, String level, String title, String evidence, String advice,
                     String actionTitle, String actionDetail, boolean executable, String marketingGoal) {
        InsightDtos.AnomalyVO a = new InsightDtos.AnomalyVO();
        a.setCode(code);
        a.setLevel(level);
        a.setTitle(title);
        a.setEvidence(evidence);
        a.setAdvice(advice);
        d.getAnomalies().add(a);
        if (actionTitle != null) {
            InsightDtos.ActionVO act = new InsightDtos.ActionVO();
            act.setCode(code);
            act.setTitle(actionTitle);
            act.setDetail(actionDetail);
            act.setExecutable(executable);
            act.setMarketingGoal(marketingGoal);
            d.getActions().add(act);
        }
    }
}
