package com.restaurant.saas.insight.service;

import com.restaurant.saas.api.insight.InsightApiDtos;
import com.restaurant.saas.insight.dto.InsightDtos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 规则诊断阈值测试（纯规则、无 Spring）：异常命中、健康亮点、部分数据源缺失、阈值可配置、无销售场景。
 * 规则顺序：营收 → 复购 → 门店差距 → 商品动销 → 沉睡会员 → 券核销。
 */
class InsightDiagnosisRulesTest {

    @Test
    void refundAndTicketThresholds() {
        InsightSnapshot s=snapshot();
        InsightApiDtos.PeriodOverview cur=overview("400",10,"40",0,0,0);
        cur.setRefundAmount(new BigDecimal("100"));
        s.setTrade(trade(cur,overview("500",10,"50",0,0,0)));
        assertThat(rules().diagnose(s).getAnomalies()).extracting("code").contains("REFUND_PRESSURE","TICKET_DROP");
        cur.setRefundAmount(BigDecimal.ONE);
        cur.setOrderCount(9);
        assertThat(rules().diagnose(s).getAnomalies()).extracting("code").doesNotContain("REFUND_PRESSURE","TICKET_DROP");
    }

    private InsightDiagnosisRules rules() {
        return new InsightDiagnosisRules(new InsightProperties());
    }

    private InsightSnapshot snapshot() {
        return new InsightSnapshot(InsightPeriod.resolve("last_30_days"));
    }

    private InsightApiDtos.PeriodOverview overview(String paid, long orders, String avg, int paying, int repeat, double repeatRate) {
        InsightApiDtos.PeriodOverview o = new InsightApiDtos.PeriodOverview();
        o.setPaidAmount(new BigDecimal(paid));
        o.setOrderCount(orders);
        o.setAvgTicket(new BigDecimal(avg));
        o.setPayingMembers(paying);
        o.setRepeatBuyers(repeat);
        o.setRepeatRate(repeatRate);
        return o;
    }

    private InsightApiDtos.TradeReport trade(InsightApiDtos.PeriodOverview cur, InsightApiDtos.PeriodOverview prev) {
        InsightApiDtos.TradeReport t = new InsightApiDtos.TradeReport();
        t.setCurrent(cur);
        t.setPrevious(prev);
        return t;
    }

    private InsightApiDtos.StoreSales store(long id, String paid, long orders) {
        InsightApiDtos.StoreSales s = new InsightApiDtos.StoreSales();
        s.setStoreId(id);
        s.setPaidAmount(new BigDecimal(paid));
        s.setOrderCount(orders);
        return s;
    }

    private InsightApiDtos.MemberHealth health(long total, long dormant, double rate) {
        InsightApiDtos.MemberHealth h = new InsightApiDtos.MemberHealth();
        h.setTotalMembers(total);
        h.setNewMembers(10);
        h.setDormantMembers(dormant);
        h.setNeverPurchasedMembers(40);
        h.setDormantRate(rate);
        h.setDormantDays(30);
        return h;
    }

    private InsightApiDtos.CouponEffect coupon(long granted, long used, double usedRate) {
        InsightApiDtos.CouponEffect c = new InsightApiDtos.CouponEffect();
        c.setGranted(granted);
        c.setUsed(used);
        c.setUsedRate(usedRate);
        return c;
    }

    @Test
    @DisplayName("全面恶化：命中营收下滑/复购偏低/门店差距/动销偏低/沉睡偏高/券核销偏低，唯一可执行动作是沉睡会员召回券")
    void unhealthyDataHitsAllRules() {
        InsightSnapshot s = snapshot();
        InsightApiDtos.TradeReport t = trade(overview("20000.00", 100, "200.00", 80, 12, 0.15),
                overview("26000.00", 104, "250.00", 90, 20, 0.222));
        t.setStoreRanking(Arrays.asList(store(101L, "16000.00", 80), store(102L, "4000.00", 20)));
        t.setSoldProductCount(2);
        s.setTrade(t);
        s.setMemberHealth(health(200, 80, 0.40));
        s.setCouponEffect(coupon(50, 4, 0.08));
        InsightApiDtos.ProductCatalog cat = new InsightApiDtos.ProductCatalog();
        cat.setOnSaleProductCount(20);
        s.setCatalog(cat);
        s.getStoreNames().put(101L, "湖滨店");
        s.getStoreNames().put(102L, "城西店");

        InsightDiagnosis d = rules().diagnose(s);

        List<String> codes = new ArrayList<>();
        for (InsightDtos.AnomalyVO a : d.getAnomalies()) codes.add(a.getCode());
        assertThat(codes).containsExactly("REVENUE_DROP", "REPEAT_LOW", "TICKET_DROP", "STORE_GAP", "SLOW_MOVING", "CHURN_HIGH", "COUPON_LOW");

        // 营收下滑：20000 vs 26000 → -23.1%，超过预警线 2 倍（-20%）判为 HIGH
        InsightDtos.AnomalyVO revenue = d.getAnomalies().get(0);
        assertThat(revenue.getLevel()).isEqualTo("HIGH");
        assertThat(revenue.getTitle()).isEqualTo("营收环比下滑");
        assertThat(revenue.getEvidence()).contains("¥20,000.00").contains("¥26,000.00").contains("-23.1%");

        // 门店差距：4000 / 16000 = 25%，证据带门店名
        InsightDtos.AnomalyVO storeGap = d.getAnomalies().get(3);
        assertThat(storeGap.getTitle()).isEqualTo("门店营收差距偏大");
        assertThat(storeGap.getEvidence()).contains("湖滨店").contains("城西店").contains("25.0%");

        // 动销率：2 / 20 = 10%
        InsightDtos.AnomalyVO slow = d.getAnomalies().get(4);
        assertThat(slow.getEvidence()).contains("20 个").contains("2 个").contains("10.0%");

        // 沉睡率 40%：达到 2 倍预警线（20%）判为 HIGH
        InsightDtos.AnomalyVO churn = d.getAnomalies().get(5);
        assertThat(churn.getLevel()).isEqualTo("HIGH");
        assertThat(churn.getEvidence()).contains("200 人").contains("80 人").contains("40.0%").contains("30 天");

        // 券核销率 8% < 15%
        InsightDtos.AnomalyVO coupon = d.getAnomalies().get(6);
        assertThat(coupon.getEvidence()).contains("50 张").contains("4 张").contains("8.0%");

        // 行动建议：每条异常对应一条；只有沉睡会员召回可转交营销 Agent 执行
        assertThat(d.getActions()).hasSize(6);
        long executable = d.getActions().stream().filter(InsightDtos.ActionVO::isExecutable).count();
        assertThat(executable).isEqualTo(1);
        InsightDtos.ActionVO action = d.getActions().stream().filter(InsightDtos.ActionVO::isExecutable).findFirst().get();
        assertThat(action.getCode()).isEqualTo("CHURN_HIGH");
        assertThat(action.getTitle()).isEqualTo("给沉睡会员发满50减10召回券");
        // 目标句式必须能被营销 Agent 的内置规则解析（含「沉睡」→ 30 天未到店分群 + 满50减10 券）
        assertThat(action.getMarketingGoal()).isEqualTo("给沉睡会员发一张满50减10的券，明天开始持续7天，执行并告诉我结果");
        assertThat(d.getHighlights()).isEmpty();
    }

    @Test
    @DisplayName("经营健康：不命中任何异常，输出亮点（营收增长/复购提升/券核销达标/动销达标）")
    void healthyDataProducesHighlightsOnly() {
        InsightSnapshot s = snapshot();
        InsightApiDtos.TradeReport t = trade(overview("30000.00", 100, "300.00", 80, 40, 0.50),
                overview("25000.00", 90, "277.78", 80, 32, 0.40));
        t.setStoreRanking(Arrays.asList(store(101L, "15000.00", 50), store(102L, "12000.00", 42)));
        t.setSoldProductCount(8);
        s.setTrade(t);
        s.setMemberHealth(health(100, 0, 0.0));
        s.setCouponEffect(coupon(30, 12, 0.40));
        InsightApiDtos.ProductCatalog cat = new InsightApiDtos.ProductCatalog();
        cat.setOnSaleProductCount(10);
        s.setCatalog(cat);

        InsightDiagnosis d = rules().diagnose(s);

        assertThat(d.getAnomalies()).isEmpty();
        assertThat(d.getActions()).isEmpty();
        assertThat(d.getHighlights()).anyMatch(h -> h.contains("营收环比增长") && h.contains("+20.0%"));
        assertThat(d.getHighlights()).anyMatch(h -> h.contains("复购率 50.0%") && h.contains("+10.0pct"));
        assertThat(d.getHighlights()).anyMatch(h -> h.contains("券核销率 40.0%"));
        assertThat(d.getHighlights()).anyMatch(h -> h.contains("商品动销率 80.0%"));
        assertThat(d.getHighlights()).anyMatch(h -> h.contains("暂无超过 30 天未到店的沉睡会员"));
    }

    @Test
    @DisplayName("部分数据源不可用：交易缺失时跳过交易/商品规则，仍基于会员数据输出沉睡异常")
    void partialDataSkipsDependentRules() {
        InsightSnapshot s = snapshot();
        s.setMemberHealth(health(50, 20, 0.40));
        // trade / couponEffect / catalog 均为 null（对应服务不可用）

        InsightDiagnosis d = rules().diagnose(s);

        assertThat(d.getAnomalies()).hasSize(1);
        assertThat(d.getAnomalies().get(0).getCode()).isEqualTo("CHURN_HIGH");
        assertThat(d.getActions()).hasSize(1);
        assertThat(d.getActions().get(0).isExecutable()).isTrue();
    }

    @Test
    @DisplayName("阈值可配置：复购率基准从 25% 调到 5% 后，10% 的复购率不再触发 REPEAT_LOW")
    void thresholdsAreConfigurable() {
        InsightProperties props = new InsightProperties();
        InsightDiagnosisRules rules = new InsightDiagnosisRules(props);
        InsightSnapshot s = snapshot();
        InsightApiDtos.TradeReport t = trade(overview("10000.00", 60, "166.67", 20, 2, 0.10),
                overview("10000.00", 60, "166.67", 20, 2, 0.10));
        t.setStoreRanking(Arrays.asList(store(101L, "10000.00", 60)));
        s.setTrade(t);

        assertThat(rules.diagnose(s).getAnomalies()).extracting(InsightDtos.AnomalyVO::getCode).contains("REPEAT_LOW");

        props.getRules().setRepeatRateMin(0.05);
        assertThat(rules.diagnose(s).getAnomalies()).extracting(InsightDtos.AnomalyVO::getCode).doesNotContain("REPEAT_LOW");
    }

    @Test
    @DisplayName("期内无有效订单：只给出 NO_SALES_DATA，不再评估动销率与门店差距")
    void noSalesPeriod() {
        InsightSnapshot s = snapshot();
        InsightApiDtos.TradeReport t = trade(overview("0.00", 0, "0.00", 0, 0, 0.0),
                overview("0.00", 0, "0.00", 0, 0, 0.0));
        t.setStoreRanking(Arrays.asList(store(101L, "0.00", 0), store(102L, "0.00", 0)));
        s.setTrade(t);
        InsightApiDtos.ProductCatalog cat = new InsightApiDtos.ProductCatalog();
        cat.setOnSaleProductCount(20);
        s.setCatalog(cat);
        s.setCouponEffect(coupon(8, 0, 0.0));

        InsightDiagnosis d = rules().diagnose(s);

        assertThat(d.getAnomalies()).extracting(InsightDtos.AnomalyVO::getCode).contains("NO_SALES_DATA");
        assertThat(d.getAnomalies()).extracting(InsightDtos.AnomalyVO::getCode).doesNotContain("SLOW_MOVING", "STORE_GAP");
        // 券规则仍独立生效
        assertThat(d.getAnomalies()).extracting(InsightDtos.AnomalyVO::getCode).contains("COUPON_LOW");
    }
}
