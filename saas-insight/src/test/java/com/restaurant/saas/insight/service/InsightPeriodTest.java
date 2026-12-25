package com.restaurant.saas.insight.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** 统计周期解析与环比基线：枚举、自然语言识别、等长上一周期。 */
class InsightPeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 24);

    @Test
    @DisplayName("近30天：包含今天共 30 天，上一周期为之前等长 30 天")
    void last30Days() {
        InsightPeriod p = InsightPeriod.resolve("last_30_days", TODAY);
        assertThat(p.getFrom()).isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(p.getTo()).isEqualTo(LocalDate.of(2026, 12, 24));
        assertThat(p.getPrevFrom()).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(p.getPrevTo()).isEqualTo(LocalDate.of(2026, 11, 24));
    }

    @Test
    @DisplayName("上月：自然月整月，上一周期为再上一个月整月（天数不同也按实际日历）")
    void lastMonth() {
        InsightPeriod p = InsightPeriod.resolve("last_month", TODAY);
        assertThat(p.getLabel()).isEqualTo("上月");
        assertThat(p.getFrom()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(p.getTo()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(p.getPrevFrom()).isEqualTo(LocalDate.of(2026, 10, 2));
        assertThat(p.getPrevTo()).isEqualTo(LocalDate.of(2026, 10, 31));
    }

    @Test
    @DisplayName("本周 / 上周：周一为一周起点")
    void weekPeriods() {
        InsightPeriod thisWeek = InsightPeriod.resolve("this_week", TODAY);
        assertThat(thisWeek.getFrom()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(thisWeek.getTo()).isEqualTo(TODAY);

        InsightPeriod lastWeek = InsightPeriod.resolve("last_week", TODAY);
        assertThat(lastWeek.getFrom()).isEqualTo(LocalDate.of(2026, 12, 14));
        assertThat(lastWeek.getTo()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(lastWeek.getPrevFrom()).isEqualTo(LocalDate.of(2026, 12, 7));
        assertThat(lastWeek.getPrevTo()).isEqualTo(LocalDate.of(2026, 12, 13));
    }

    @Test
    @DisplayName("空值/未知枚举回退近30天")
    void fallbackToDefault() {
        assertThat(InsightPeriod.resolve(null, TODAY).getKey()).isEqualTo(InsightPeriod.LAST_30_DAYS);
        assertThat(InsightPeriod.resolve("whatever", TODAY).getKey()).isEqualTo(InsightPeriod.LAST_30_DAYS);
    }

    @Test
    @DisplayName("自然语言识别统计周期：上个月 / 本月 / 上周 / 近7天 / 未说明默认近30天")
    void detectFromGoal() {
        assertThat(InsightPeriod.detectFromGoal("帮我看看上个月经营情况", TODAY).getKey()).isEqualTo(InsightPeriod.LAST_MONTH);
        assertThat(InsightPeriod.detectFromGoal("这个月生意怎么样", TODAY).getKey()).isEqualTo(InsightPeriod.THIS_MONTH);
        assertThat(InsightPeriod.detectFromGoal("上周哪家店最差", TODAY).getKey()).isEqualTo(InsightPeriod.LAST_WEEK);
        assertThat(InsightPeriod.detectFromGoal("最近7天券核销如何", TODAY).getKey()).isEqualTo(InsightPeriod.LAST_7_DAYS);
        assertThat(InsightPeriod.detectFromGoal("看看经营情况", TODAY).getKey()).isEqualTo(InsightPeriod.LAST_30_DAYS);
    }
}
