package com.restaurant.saas.insight.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/** 经营参谋数字格式化：金额、百分比、环比统一口径（保留 1 位小数、四舍五入），保证报告/证据/工具摘要写法一致。 */
final class InsightFmt {

    private InsightFmt() {
    }

    static double round1(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return 0.0;
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    static String money(BigDecimal v) {
        BigDecimal n = v == null ? BigDecimal.ZERO : v;
        return "¥" + String.format(Locale.ROOT, "%,.2f", n);
    }

    /** 0~1 的比例转百分比文本：0.185 -> "18.5%" */
    static String pct(double ratio) {
        return String.format(Locale.ROOT, "%.1f%%", ratio * 100);
    }

    /** 已经是百分数数值转文本：18.5 -> "18.5%" */
    static String pctValue(double pct) {
        return String.format(Locale.ROOT, "%.1f%%", pct);
    }

    /** 带正负号的百分比：12.3 -> "+12.3%"，-4.1 -> "-4.1%" */
    static String signedPct(double pct) {
        return String.format(Locale.ROOT, "%+.1f%%", pct);
    }

    /** 带正负号的变化（百分点）：-3.2 -> "-3.2pct" */
    static String signedPt(double pct) {
        return String.format(Locale.ROOT, "%+.1fpct", pct);
    }

    /** 环比变化率（%）：上期为 0 或空时视为 0（无法计算）。结果保留 1 位小数。 */
    static double changePct(BigDecimal cur, BigDecimal prev) {
        if (cur == null || prev == null || prev.signum() == 0) return 0.0;
        return cur.subtract(prev).multiply(BigDecimal.valueOf(100))
                .divide(prev, 1, RoundingMode.HALF_UP).doubleValue();
    }
}
