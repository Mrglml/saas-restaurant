package com.restaurant.saas.marketing.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Agent 内置规则规划器（未配置大模型或大模型不可用时的多步规划）：
 * 把一句话目标解析为「简单活动创建」或「定向发券全链路（建分群→建券模板→建定向活动→启用→执行→查结果）」计划，
 * 由 {@code AiMarketingAgentService} 通过 {@link MarketingAgentTools} 逐步执行并产出轨迹。
 */
public final class MarketingGoalRules {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String NUM = "(\\d+(?:\\.\\d+)?|[零〇一二两三四五六七八九十百千]+)";

    private MarketingGoalRules() {
    }

    /** 解析后的执行计划。 */
    public static class Plan {
        public String mode;      // CAMPAIGN / ACTIVITY / INVALID
        public String planText;
        public String error;

        // 简单活动
        public String activityType;
        public String activityName;
        public String activityDescription;
        public ObjectNode ruleJson;
        public LocalDateTime startTime;
        public LocalDateTime endTime;
        public boolean autoEnable;

        // 定向发券
        public String segmentName;
        public String segmentLabel;
        public ObjectNode segmentRule;
        public String couponName;
        public ObjectNode couponRule;
        public int couponQty = 1;
        public int couponPerMemberLimit = 1;
        public int couponValidDays = 30;
        public String campaignName;
        public boolean enableCampaign = true;
        public boolean executeCampaign = true;
    }

    public static Plan parse(String goal, LocalDateTime now) {
        String text = goal == null ? "" : goal.trim();
        boolean campaignIntent = text.matches(".*(发.{0,4}券|发券|定向|精准营销|优惠券|券).*")
                && text.matches(".*(会员|用户|人群|分群|客户|沉睡|唤醒|新客|全部|所有|全体|等级|积分).*");
        if (campaignIntent) return parseCampaign(text, now);
        return parseSimple(text, now);
    }

    // ===================== 计划生成 =====================

    private static Plan parseSimple(String text, LocalDateTime now) {
        Plan p = new Plan();
        p.mode = "ACTIVITY";
        ActivityTextRules.Draft d = ActivityTextRules.parse(text, now);
        if (!d.recognized || d.error != null) {
            p.mode = "INVALID";
            p.error = d.error == null ? "没有理解这个目标，请换个说法。" : d.error;
            p.planText = "未能识别目标：" + p.error;
            return p;
        }
        p.activityType = d.activityType;
        p.activityName = d.name;
        p.activityDescription = d.description;
        p.ruleJson = d.ruleJson;
        p.startTime = d.startTime;
        p.endTime = d.endTime;
        p.autoEnable = text.matches(".*(启用|上线|发布|生效).*");
        p.planText = "识别为活动创建：" + ActivityTextRules.typeName(d.activityType) + "「" + d.name + "」；计划：校验规则 → 创建活动"
                + (p.autoEnable ? " → 启用" : "（草稿）") + " → 回查确认。";
        return p;
    }

    private static Plan parseCampaign(String text, LocalDateTime now) {
        Plan p = new Plan();
        p.mode = "CAMPAIGN";

        // ---- 时间窗 ----
        LocalDateTime[] range = ActivityTextRules.parseTimeRange(text, now);
        p.startTime = range[0];
        p.endTime = range[1];

        // ---- 每人张数 / 限领 / 有效期 ----
        Integer per = firstInt(text, "每人\\s*(?:限领|最多|可领)?\\s*" + NUM + "\\s*张");
        p.couponQty = per == null || per < 1 ? 1 : per;
        Integer limit = firstInt(text, "每人限领\\s*" + NUM + "\\s*张");
        p.couponPerMemberLimit = Math.max(p.couponQty, limit == null ? 0 : limit);
        Integer days = firstInt(text, "(?:有效|有效期|领取后)\\s*" + NUM + "\\s*天");
        p.couponValidDays = days == null || days < 1 ? 30 : days;

        // ---- 券面规则 ----
        String couponName = null;
        ObjectNode rule = MAPPER.createObjectNode();
        Matcher fix = Pattern.compile("满\\s*" + NUM + "\\s*(?:元|块)?\\s*减\\s*" + NUM + "\\s*(?:元|块)?").matcher(text);
        Matcher pct = Pattern.compile("满\\s*" + NUM + "\\s*(?:元|块)?\\s*(?:打|享)?\\s*" + NUM + "\\s*折").matcher(text);
        Matcher noTh = Pattern.compile("(?:无门槛|立减券?)?\\s*" + NUM + "\\s*元\\s*(?:无门槛)?\\s*券|无门槛\\s*" + NUM + "\\s*元").matcher(text);
        if (fix.find()) {
            BigDecimal th = ActivityTextRules.numOf(fix.group(1));
            BigDecimal disc = ActivityTextRules.numOf(fix.group(2));
            if (th == null || disc == null) return invalid("满减券面无法解析，请例如「满100减20的券」");
            rule.put("couponType", "FIXED");
            rule.put("thresholdAmount", th);
            rule.put("discountAmount", disc);
            rule.put("discountRate", BigDecimal.ONE);
            couponName = "满" + plain(th) + "减" + plain(disc) + "券";
        } else if (pct.find()) {
            BigDecimal th = ActivityTextRules.numOf(pct.group(1));
            BigDecimal rate = ActivityTextRules.rateOf(pct.group(2));
            if (th == null || rate == null) return invalid("折扣券面无法解析，请例如「满200打8.5折的券」");
            rule.put("couponType", "PERCENT");
            rule.put("thresholdAmount", th);
            rule.put("discountAmount", BigDecimal.ZERO);
            rule.put("discountRate", rate);
            couponName = "满" + plain(th) + "打" + fmtRate(rate) + "折券";
        } else if (noTh.find()) {
            String g = noTh.group(1) != null ? noTh.group(1) : noTh.group(2);
            BigDecimal amt = ActivityTextRules.numOf(g);
            if (amt == null) return invalid("无门槛券金额无法解析，请例如「无门槛5元券」");
            rule.put("couponType", "NO_THRESHOLD");
            rule.put("thresholdAmount", BigDecimal.ZERO);
            rule.put("discountAmount", amt);
            rule.put("discountRate", BigDecimal.ONE);
            couponName = "无门槛" + plain(amt) + "元券";
        } else {
            rule.put("couponType", "NO_THRESHOLD");
            rule.put("thresholdAmount", BigDecimal.ZERO);
            rule.put("discountAmount", new BigDecimal("5"));
            rule.put("discountRate", BigDecimal.ONE);
            couponName = "无门槛5元券";
        }
        rule.put("validType", "DAYS_AFTER_GRANT");
        rule.put("validDays", p.couponValidDays);
        rule.put("perMemberLimit", p.couponPerMemberLimit);
        p.couponRule = rule;
        p.couponName = couponName;
        p.campaignName = "AI·定向发券·" + couponName;
        if (p.campaignName.length() > 30) p.campaignName = p.campaignName.substring(0, 30);

        // ---- 目标分群 ----
        ObjectNode segRule = MAPPER.createObjectNode();
        String label;
        Matcher lvl = Pattern.compile("(?:会员等级|等级|V|v)\\s*(" + NUM + ")\\s*(?:以上|及以上)?").matcher(text);
        Matcher pts = Pattern.compile("积分\\s*(?:≥|>=|满|超过|大于)?\\s*(" + NUM + ")").matcher(text);
        if (lvl.find()) {
            BigDecimal n = ActivityTextRules.numOf(lvl.group(1));
            int level = n == null ? 1 : Math.max(n.intValue(), 1);
            addCond(segRule, "level", ">=", level);
            label = "等级≥" + level + "会员";
        } else if (pts.find()) {
            BigDecimal n = ActivityTextRules.numOf(pts.group(1));
            int points = n == null ? 1 : Math.max(n.intValue(), 1);
            addCond(segRule, "points", ">=", points);
            label = "积分≥" + points + "会员";
        } else if (text.matches(".*(沉睡|流失|唤醒|召回).*")) {
            addCond(segRule, "last_order_days", ">=", 30);
            label = "沉睡会员（30天未消费）";
        } else if (text.matches(".*(新客|新会员|新用户|新注册).*")) {
            addCond(segRule, "register_days", "<=", 7);
            label = "新会员（注册7天内）";
        } else {
            addCond(segRule, "level", ">=", 1);
            label = "全部会员";
        }
        p.segmentRule = segRule;
        p.segmentLabel = label;
        p.segmentName = "AI·" + label;
        if (p.segmentName.length() > 60) p.segmentName = p.segmentName.substring(0, 60);

        // ---- 执行开关 ----
        boolean draftOnly = text.matches(".*(草稿|不要启用|先不启用|暂不启用|先别启用).*");
        boolean noExecute = text.matches(".*(不要执行|别执行|暂不执行|不执行|先不执行|只创建).*") || draftOnly;
        p.enableCampaign = !draftOnly;
        p.executeCampaign = !noExecute;

        p.planText = "识别为定向发券：目标分群「" + label + "」→ 券面「" + couponName + "」每人 " + p.couponQty
                + " 张（限领 " + p.couponPerMemberLimit + " 张，领取后 " + p.couponValidDays + " 天有效）；计划：校验券规则 → 建分群并刷新快照 → 建并启用券模板 → 建定向发券活动"
                + (p.enableCampaign ? "并启用" : "（草稿）") + (p.executeCampaign ? " → 执行 → 查询结果" : "") + "。";
        return p;
    }

    private static Plan invalid(String msg) {
        Plan p = new Plan();
        p.mode = "INVALID";
        p.error = msg;
        p.planText = "未能解析目标：" + msg;
        return p;
    }

    private static void addCond(ObjectNode segRule, String field, String op, int value) {
        ArrayNode arr = segRule.putArray("and");
        ObjectNode cond = arr.addObject();
        cond.put("field", field);
        cond.put("op", op);
        cond.put("value", value);
    }

    private static Integer firstInt(String text, String regex) {
        Matcher m = Pattern.compile(regex).matcher(text);
        if (!m.find()) return null;
        BigDecimal v = ActivityTextRules.numOf(m.group(1));
        return v == null ? null : v.intValue();
    }

    private static String plain(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }

    private static String fmtRate(BigDecimal rate) {
        return rate.multiply(BigDecimal.TEN).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
