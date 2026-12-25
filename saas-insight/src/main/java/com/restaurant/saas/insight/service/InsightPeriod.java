package com.restaurant.saas.insight.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/**
 * 统计周期：把枚举键或自然语言（上个月 / 近7天 / 本周…）解析成 [from, to] 与等长的上一周期 [prevFrom, prevTo]，
 * 供各服务内部数据接口与诊断规则共用，保证「环比」口径一致。
 */
public final class InsightPeriod {

    public static final String LAST_7_DAYS = "last_7_days";
    public static final String LAST_14_DAYS = "last_14_days";
    public static final String LAST_30_DAYS = "last_30_days";
    public static final String THIS_WEEK = "this_week";
    public static final String LAST_WEEK = "last_week";
    public static final String THIS_MONTH = "this_month";
    public static final String LAST_MONTH = "last_month";
    public static final String DEFAULT_KEY = LAST_30_DAYS;

    private final String key;
    private final String label;
    private final LocalDate from;
    private final LocalDate to;
    private final LocalDate prevFrom;
    private final LocalDate prevTo;

    private InsightPeriod(String key, String label, LocalDate from, LocalDate to) {
        this.key = key;
        this.label = label;
        this.from = from;
        this.to = to;
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        this.prevTo = from.minusDays(1);
        this.prevFrom = prevTo.minusDays(days - 1);
    }

    /** 按枚举键解析；null / 空 / 不支持时回退近 30 天。 */
    public static InsightPeriod resolve(String key) {
        return resolve(key, LocalDate.now());
    }

    public static InsightPeriod resolve(String key, LocalDate today) {
        String k = key == null ? "" : key.trim().toLowerCase();
        switch (k) {
            case LAST_7_DAYS:
                return new InsightPeriod(LAST_7_DAYS, "近7天", today.minusDays(6), today);
            case LAST_14_DAYS:
                return new InsightPeriod(LAST_14_DAYS, "近14天", today.minusDays(13), today);
            case LAST_30_DAYS:
                return new InsightPeriod(LAST_30_DAYS, "近30天", today.minusDays(29), today);
            case THIS_WEEK: {
                LocalDate mon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                return new InsightPeriod(THIS_WEEK, "本周", mon, today);
            }
            case LAST_WEEK: {
                LocalDate thisMon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                LocalDate lastMon = thisMon.minusWeeks(1);
                return new InsightPeriod(LAST_WEEK, "上周", lastMon, lastMon.plusDays(6));
            }
            case THIS_MONTH: {
                LocalDate first = today.withDayOfMonth(1);
                return new InsightPeriod(THIS_MONTH, "本月", first, today);
            }
            case LAST_MONTH: {
                LocalDate first = today.withDayOfMonth(1).minusMonths(1);
                LocalDate last = first.with(TemporalAdjusters.lastDayOfMonth());
                return new InsightPeriod(LAST_MONTH, "上月", first, last);
            }
            default:
                return new InsightPeriod(LAST_30_DAYS, "近30天", today.minusDays(29), today);
        }
    }

    /** 从一句话目标里识别统计周期（内置规则兜底路径用；无法识别时默认近 30 天）。 */
    public static InsightPeriod detectFromGoal(String goal, LocalDate today) {
        String g = goal == null ? "" : goal;
        if (g.matches(".*(上个月|上月).*")) return resolve(LAST_MONTH, today);
        if (g.matches(".*(本月|这个月|这月).*")) return resolve(THIS_MONTH, today);
        if (g.matches(".*(上周|上星期).*")) return resolve(LAST_WEEK, today);
        if (g.matches(".*(本周|这周|这星期).*")) return resolve(THIS_WEEK, today);
        if (g.matches(".*(近7天|最近7天|过去7天|近一周|最近一周).*")) return resolve(LAST_7_DAYS, today);
        if (g.matches(".*(近14天|最近14天|过去14天|近两周|最近两周).*")) return resolve(LAST_14_DAYS, today);
        return resolve(DEFAULT_KEY, today);
    }

    public String getKey() { return key; }
    public String getLabel() { return label; }
    public LocalDate getFrom() { return from; }
    public LocalDate getTo() { return to; }
    public LocalDate getPrevFrom() { return prevFrom; }
    public LocalDate getPrevTo() { return prevTo; }

    /** 供工具返回的周期描述对象。 */
    public String describe() {
        return label + "（" + from + " ~ " + to + "，对比周期 " + prevFrom + " ~ " + prevTo + "）";
    }
}
