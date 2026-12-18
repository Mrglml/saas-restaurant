package com.restaurant.saas.marketing.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 营销活动自然语言规则引擎（不依赖大模型即可离线演示）：
 * 从中文描述（含语音转写）中解析活动类型、规则参数与时间窗，输出与 {@code ActivitySchemaValidator} 对齐的 ruleJson。
 * 支持：满减、满折、商品折扣、第 N 份折扣/立减、满量折扣/立减/打包价、下单送积分/成长、
 * 满额/满次送积分/成长、支付立减、充值满赠/固定档、签到/新人/开卡/入会/评价/邀请/节日有礼。
 * 金额与数量支持阿拉伯数字与简单中文数字（一~九千，含"两"）；折扣支持 8.5折 / 85折 / 八五折 / 半价。
 */
public final class ActivityTextRules {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 助手支持对话创建的活动类型（均为无需商品明细/SKU 即可通过校验的类型）。 */
    public static final Map<String, String> SUPPORTED_TYPES = new LinkedHashMap<>();

    static {
        SUPPORTED_TYPES.put("ORDER_FULL_REDUCE", "满额立减");
        SUPPORTED_TYPES.put("ORDER_FULL_DISCOUNT", "满额打折");
        SUPPORTED_TYPES.put("ITEM_DISCOUNT", "商品折扣");
        SUPPORTED_TYPES.put("NTH_DISCOUNT", "第 N 份折扣");
        SUPPORTED_TYPES.put("NTH_REDUCE", "第 N 份立减");
        SUPPORTED_TYPES.put("QTY_BUNDLE_PRICE", "满量打包一口价");
        SUPPORTED_TYPES.put("QTY_DISCOUNT", "满量商品折扣");
        SUPPORTED_TYPES.put("QTY_REDUCE", "满量商品立减");
        SUPPORTED_TYPES.put("ORDER_REWARD", "消费有礼（按消费金额送积分/成长）");
        SUPPORTED_TYPES.put("ORDER_FULL_AMOUNT_REWARD", "满额送积分/券");
        SUPPORTED_TYPES.put("ORDER_FULL_TIMES_REWARD", "满次送积分/券");
        SUPPORTED_TYPES.put("PAY_IMMEDIATE_REDUCE", "支付立减");
        SUPPORTED_TYPES.put("TOPUP_FULL_GIFT", "充值满赠");
        SUPPORTED_TYPES.put("TOPUP_FIXED_GIFT", "充值固定档赠送");
        SUPPORTED_TYPES.put("ORDER_FULL_GIFT", "满额赠礼");
        SUPPORTED_TYPES.put("SIGN_IN", "签到");
        SUPPORTED_TYPES.put("NEW_MEMBER_GIFT", "新人有礼");
        SUPPORTED_TYPES.put("OPEN_CARD_GIFT", "开卡有礼");
        SUPPORTED_TYPES.put("JOIN_MEMBER_GIFT", "加入会员送礼");
        SUPPORTED_TYPES.put("REVIEW_REWARD", "评价有礼");
        SUPPORTED_TYPES.put("INVITE_TASK", "邀请有礼");
        SUPPORTED_TYPES.put("FESTIVAL_GIFT", "节日有礼");
    }

    public static final List<String> EXAMPLES = Arrays.asList(
            "满100减20，明天开始，持续7天",
            "满200打8.5折，本周有效",
            "全场9折，长期有效",
            "第二份半价",
            "买2件减10元",
            "充值满200送30",
            "下单每消费1元送2积分",
            "满3单送50积分",
            "每天签到送5积分",
            "新人有礼送50积分和10成长值");

    private static final String NUM = "(\\d+(?:\\.\\d+)?|[零〇一二两三四五六七八九十百千]+)";

    private ActivityTextRules() {
    }

    public static String typeName(String code) {
        String n = SUPPORTED_TYPES.get(code);
        return n == null ? code : n;
    }

    public static boolean isSupported(String code) {
        return code != null && SUPPORTED_TYPES.containsKey(code);
    }

    /** 规则解析结果。 */
    public static class Draft {
        public boolean recognized;
        public String activityType;
        public String name;
        public String description;
        public ObjectNode ruleJson;
        public LocalDateTime startTime;
        public LocalDateTime endTime;
        public String error;
        public List<String> warnings = new ArrayList<>();
        public List<String> suggestions = new ArrayList<>();
    }

    // ===================== 入口 =====================

    public static Draft parse(String raw, LocalDateTime now) {
        String t = raw == null ? "" : raw.trim();
        // 需要商品/SKU/券模板等明细的玩法不支持对话直接创建（先拦截，避免被"折扣/送券"等词误判成简单活动）
        if (t.contains("秒杀")) return unsupported("秒杀");
        if (t.contains("拼团")) return unsupported("拼团");
        if (t.contains("积分商城") || t.contains("积分兑换")) return unsupported("积分商城");
        if (t.contains("券包") || t.contains("定向发券") || t.contains("精准营销")) return unsupported("券包/定向发券/精准营销");
        Draft d = null;
        if (t.contains("签到")) {
            d = simpleReward(t, "SIGN_IN", "SIGN_IN", false, 5, null, "每日签到");
        } else if (t.contains("充")) {
            d = parseTopup(t);
        } else if (t.contains("开卡")) {
            d = simpleReward(t, "OPEN_CARD_GIFT", "OPEN_CARD", true, 30, null, "开卡有礼");
        } else if (t.contains("入会") || t.contains("加入会员")) {
            d = simpleReward(t, "JOIN_MEMBER_GIFT", "JOIN_MEMBER", true, 20, 10, "入会有礼");
        } else if (t.contains("新人") || t.contains("注册")) {
            d = simpleReward(t, "NEW_MEMBER_GIFT", "REGISTER", true, 50, null, "新人有礼");
        } else if (t.contains("评价")) {
            d = simpleReward(t, "REVIEW_REWARD", "REVIEW", true, 10, null, "评价有礼");
        } else if (t.contains("邀请")) {
            d = simpleReward(t, "INVITE_TASK", "INVITE_REGISTER", true, 20, null, "邀请有礼");
        }
        if (d == null) d = parseFestival(t);
        if (d == null) d = parsePayment(t);
        if (d == null) d = parseNth(t);
        if (d == null) d = parseFullReduce(t);
        if (d == null) d = parseFullDiscount(t);
        if (d == null) d = parseQty(t);
        if (d == null) d = parseFullTimesReward(t);
        if (d == null) d = parseFullAmountReward(t);
        if (d == null) d = parseOrderReward(t);
        if (d == null) d = parseItemDiscount(t);

        if (d == null) {
            Draft miss = new Draft();
            miss.recognized = false;
            miss.error = "暂时没有理解这条活动描述，可以换一种说法，例如「满100减20，明天开始，持续7天」。";
            miss.suggestions = EXAMPLES;
            return miss;
        }
        if (d.error != null) {
            d.suggestions = EXAMPLES;
            return d;
        }
        // 时间窗：规则命中后统一解析（如「明天开始，持续7天」「到12月31日」「长期有效」）
        LocalDateTime[] range = parseTimeRange(t, now);
        d.startTime = range[0];
        d.endTime = range[1];
        d.recognized = true;
        if (d.description == null || d.description.trim().isEmpty()) {
            String brief = t.length() > 150 ? t.substring(0, 150) : t;
            d.description = "AI 助手创建：" + brief;
        }
        if (d.name == null || d.name.trim().isEmpty()) d.name = typeName(d.activityType);
        if (d.name.length() > 60) d.name = d.name.substring(0, 60);
        return d;
    }

    // ===================== 各类玩法解析 =====================

    private static Draft unsupported(String label) {
        Draft d = new Draft();
        d.recognized = false;
        d.error = "「" + label + "」需要配置商品/SKU 或券模板等明细，暂不支持对话直接创建，请到「营销活动」页手动创建。";
        d.suggestions = EXAMPLES;
        return d;
    }

    private static Draft error(String msg) {
        Draft d = new Draft();
        d.recognized = false;
        d.error = msg;
        return d;
    }

    private static Draft draft(String type, String name, ObjectNode rule) {
        Draft d = new Draft();
        d.recognized = true;
        d.activityType = type;
        d.name = name;
        d.ruleJson = rule;
        return d;
    }

    /** 签到/新人/开卡/入会/评价/邀请等"触发即送积分/成长"的奖励型活动。 */
    private static Draft simpleReward(String t, String type, String trigger, boolean oncePerMember,
                                      Integer defaultPoints, Integer defaultGrowth, String label) {
        Integer pts = intBy(t, "(" + NUM + ")\\s*(?:个)?积分");
        Integer grw = intBy(t, "(" + NUM + ")\\s*(?:点|个)?成长值");
        if (pts == null && grw == null) {
            pts = defaultPoints;
            grw = defaultGrowth;
        }
        if (pts == null && grw == null) {
            return error("没有识别到奖励内容，请说明送多少积分或成长值，例如「签到送5积分」。");
        }
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("triggerEvent", trigger);
        rule.put("oncePerMember", oncePerMember);
        rule.set("rewards", rewards(pts, grw));
        return draft(type, label + "送" + rewardDesc(pts, grw), rule);
    }

    private static Draft parseTopup(String t) {
        Pattern p = Pattern.compile("(?:充(?:值)?)?\\s*(满)?\\s*" + NUM + "\\s*(?:元|块)?\\s*(?:送|赠)\\s*" + NUM + "\\s*(元|块|积分|成长值)?");
        Matcher m = p.matcher(t);
        List<BigDecimal[]> pairs = new ArrayList<>();
        List<String> units = new ArrayList<>();
        boolean anyFull = false;
        while (m.find()) {
            BigDecimal pay = numOf(m.group(2));
            BigDecimal gift = numOf(m.group(3));
            if (pay == null || gift == null) continue;
            if (m.group(1) != null) anyFull = true;
            pairs.add(new BigDecimal[]{pay, gift});
            units.add(m.group(4) == null ? "元" : m.group(4));
        }
        if (pairs.isEmpty()) {
            // 含"充"字但不是充值赠送（如"充值活动"）→ 交给后续规则尝试；仍不命中则全流程最终报未理解
            return null;
        }
        for (String u : units) {
            if ("成长值".equals(u)) {
                return error("充值赠送暂只支持赠送金额或积分，不支持成长值。");
            }
        }
        if (anyFull) {
            BigDecimal pay = pairs.get(0)[0];
            BigDecimal gift = pairs.get(0)[1];
            boolean isPoints = "积分".equals(units.get(0));
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("thresholdAmount", pay);
            rule.put("giftAmount", isPoints ? BigDecimal.ZERO : gift);
            rule.put("giftPoints", isPoints ? gift : BigDecimal.ZERO);
            String unitTxt = isPoints ? "积分" : "元";
            return draft("TOPUP_FULL_GIFT", "充值满" + plain(pay) + "送" + plain(gift) + unitTxt, rule);
        }
        ObjectNode rule = MAPPER.createObjectNode();
        ArrayNode tiers = rule.putArray("tiers");
        for (int i = 0; i < pairs.size(); i++) {
            boolean isPoints = "积分".equals(units.get(i));
            ObjectNode tier = tiers.addObject();
            tier.put("payAmount", pairs.get(i)[0]);
            tier.put("giftAmount", isPoints ? BigDecimal.ZERO : pairs.get(i)[1]);
            tier.put("giftPoints", isPoints ? pairs.get(i)[1] : BigDecimal.ZERO);
        }
        String name;
        if (pairs.size() == 1) {
            String unitTxt = "积分".equals(units.get(0)) ? "积分" : "元";
            name = "充" + plain(pairs.get(0)[0]) + "送" + plain(pairs.get(0)[1]) + unitTxt;
        } else {
            name = "充值" + pairs.size() + "档赠送";
        }
        return draft("TOPUP_FIXED_GIFT", name, rule);
    }

    private static Draft parseFestival(String t) {
        String[][] festivals = {
                {"圣诞", "12-25"}, {"元旦", "01-01"}, {"国庆", "10-01"},
                {"情人节", "02-14"}, {"儿童节", "06-01"}, {"劳动节", "05-01"}
        };
        for (String[] f : festivals) {
            if (!t.contains(f[0])) continue;
            Integer pts = intBy(t, "(" + NUM + ")\\s*(?:个)?积分");
            Integer grw = intBy(t, "(" + NUM + ")\\s*(?:点|个)?成长值");
            if (pts == null && grw == null) pts = 20;
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("date", f[1]);
            rule.put("triggerEvent", "FESTIVAL");
            rule.set("rewards", rewards(pts, grw));
            return draft("FESTIVAL_GIFT", f[0] + "有礼送" + rewardDesc(pts, grw), rule);
        }
        return null;
    }

    private static Draft parsePayment(String t) {
        if (!t.contains("支付")) return null;
        Matcher full = Pattern.compile("支付满\\s*" + NUM + "\\s*(?:元|块)?\\s*减\\s*" + NUM + "\\s*(?:元|块)?").matcher(t);
        if (full.find()) {
            BigDecimal min = numOf(full.group(1));
            BigDecimal reduce = numOf(full.group(2));
            if (min == null || reduce == null) return null;
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("minAmount", min);
            rule.put("reduceAmount", reduce);
            return draft("PAY_IMMEDIATE_REDUCE", "支付满" + plain(min) + "减" + plain(reduce), rule);
        }
        Matcher flat = Pattern.compile("支付(?:立减|减)\\s*" + NUM + "\\s*(?:元|块)?").matcher(t);
        if (flat.find()) {
            BigDecimal amt = numOf(flat.group(1));
            if (amt == null) return null;
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("minAmount", amt);
            rule.put("reduceAmount", amt);
            return draft("PAY_IMMEDIATE_REDUCE", "支付立减" + plain(amt) + "元", rule);
        }
        return null;
    }

    private static Draft parseNth(String t) {
        Pattern p = Pattern.compile("第\\s*" + NUM + "\\s*(?:份|件|杯|个)\\s*(半价|(?:(?:打|享)?\\s*" + NUM + "\\s*折)|(?:立?减|优惠)\\s*" + NUM + "\\s*(?:元|块)?)");
        Matcher m = p.matcher(t);
        if (!m.find()) return null;
        BigDecimal n = numOf(m.group(1));
        if (n == null) return null;
        int nth = n.intValue();
        if (m.group(2) != null && "半价".equals(m.group(2).trim())) {
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("n", nth);
            rule.put("discountRate", new BigDecimal("0.50"));
            return draft("NTH_DISCOUNT", "第" + nth + "份半价", rule);
        }
        if (m.group(3) != null) {
            BigDecimal rate = rateOf(m.group(3));
            if (rate == null) return error("没有识别到折扣力度，例如「第二份8折」「第二份半价」。");
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("n", nth);
            rule.put("discountRate", rate);
            return draft("NTH_DISCOUNT", "第" + nth + "份" + fmtRate(rate) + "折", rule);
        }
        if (m.group(4) != null) {
            BigDecimal reduce = numOf(m.group(4));
            if (reduce == null) return error("没有识别到立减金额，例如「第二份减5元」。");
            ObjectNode rule = MAPPER.createObjectNode();
            rule.put("n", nth);
            rule.put("reduceAmount", reduce);
            return draft("NTH_REDUCE", "第" + nth + "份立减" + plain(reduce) + "元", rule);
        }
        return null;
    }

    private static Draft parseFullReduce(String t) {
        Pattern p = Pattern.compile("满\\s*" + NUM + "\\s*(?:元|块)?\\s*(?:减|立减|优惠)\\s*" + NUM + "\\s*(?:元|块)?");
        Matcher m = p.matcher(t);
        if (!m.find()) return null;
        BigDecimal threshold = numOf(m.group(1));
        BigDecimal reduce = numOf(m.group(2));
        if (threshold == null || reduce == null) return null;
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("thresholdAmount", threshold);
        rule.put("reduceAmount", reduce);
        return draft("ORDER_FULL_REDUCE", "满" + plain(threshold) + "减" + plain(reduce), rule);
    }

    private static Draft parseFullDiscount(String t) {
        Pattern p = Pattern.compile("满\\s*" + NUM + "\\s*(?:元|块)?\\s*(?:打|享|可享)?\\s*" + NUM + "\\s*折");
        Matcher m = p.matcher(t);
        if (!m.find()) return null;
        BigDecimal threshold = numOf(m.group(1));
        BigDecimal rate = rateOf(m.group(2));
        if (threshold == null || rate == null) return null;
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("thresholdAmount", threshold);
        rule.put("discountRate", rate);
        return draft("ORDER_FULL_DISCOUNT", "满" + plain(threshold) + "打" + fmtRate(rate) + "折", rule);
    }

    private static Draft parseQty(String t) {
        Pattern p = Pattern.compile("(?:满|买|每满)\\s*" + NUM + "\\s*(?:件|份|杯|个)\\s*(?:(?:打|享)?\\s*" + NUM + "\\s*折|(?:立)?减\\s*" + NUM + "\\s*(?:元|块)?|(?:打包价?|一口价?)?\\s*" + NUM + "\\s*元)");
        Matcher m = p.matcher(t);
        if (m.find()) {
            BigDecimal qty = numOf(m.group(1));
            if (qty == null) return null;
            int q = qty.intValue();
            if (m.group(2) != null) {
                BigDecimal rate = rateOf(m.group(2));
                if (rate == null) return error("没有识别到满量折扣力度，例如「买2件8折」。");
                ObjectNode rule = MAPPER.createObjectNode();
                rule.put("qty", q);
                rule.put("discountRate", rate);
                return draft("QTY_DISCOUNT", "满" + q + "件" + fmtRate(rate) + "折", rule);
            }
            if (m.group(3) != null) {
                BigDecimal reduce = numOf(m.group(3));
                if (reduce == null) return error("没有识别到满量立减金额，例如「买2件减10元」。");
                ObjectNode rule = MAPPER.createObjectNode();
                rule.put("qty", q);
                rule.put("reduceAmount", reduce);
                return draft("QTY_REDUCE", "满" + q + "件减" + plain(reduce) + "元", rule);
            }
            if (m.group(4) != null) {
                BigDecimal price = numOf(m.group(4));
                if (price == null) return error("没有识别到打包价，例如「满2件50元」。");
                ObjectNode rule = MAPPER.createObjectNode();
                rule.put("qty", q);
                rule.put("bundlePrice", price);
                return draft("QTY_BUNDLE_PRICE", "满" + q + "件" + plain(price) + "元", rule);
            }
        }
        // 无"满/买"前缀的「2件50元」「3份99元」
        if (!t.contains("第")) {
            Matcher plain = Pattern.compile(NUM + "\\s*(?:件|份|杯)\\s*" + NUM + "\\s*元").matcher(t);
            if (plain.find()) {
                BigDecimal qty = numOf(plain.group(1));
                BigDecimal price = numOf(plain.group(2));
                if (qty != null && price != null) {
                    int q = qty.intValue();
                    ObjectNode rule = MAPPER.createObjectNode();
                    rule.put("qty", q);
                    rule.put("bundlePrice", price);
                    return draft("QTY_BUNDLE_PRICE", "满" + q + "件" + plain(price) + "元", rule);
                }
            }
        }
        return null;
    }

    private static Draft parseFullTimesReward(String t) {
        Pattern p = Pattern.compile("满\\s*" + NUM + "\\s*(?:单|次|笔)\\s*(?:送|赠|返|奖励)\\s*" + NUM + "\\s*(?:个)?(积分|成长值)");
        Matcher m = p.matcher(t);
        if (!m.find()) return null;
        BigDecimal times = numOf(m.group(1));
        BigDecimal amount = numOf(m.group(2));
        if (times == null || amount == null) return null;
        boolean point = "积分".equals(m.group(3));
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("times", times.intValue());
        rule.set("rewards", rewards(point ? amount.intValue() : null, point ? null : amount.intValue()));
        return draft("ORDER_FULL_TIMES_REWARD", "满" + times.intValue() + "单送" + plain(amount) + m.group(3), rule);
    }

    private static Draft parseFullAmountReward(String t) {
        Pattern p = Pattern.compile("满\\s*" + NUM + "\\s*(?:元|块)?\\s*(?:送|赠|返|奖励)\\s*" + NUM + "\\s*(?:个)?(积分|成长值)");
        Matcher m = p.matcher(t);
        if (!m.find()) return null;
        BigDecimal threshold = numOf(m.group(1));
        BigDecimal amount = numOf(m.group(2));
        if (threshold == null || amount == null) return null;
        boolean point = "积分".equals(m.group(3));
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("thresholdAmount", threshold);
        rule.set("rewards", rewards(point ? amount.intValue() : null, point ? null : amount.intValue()));
        return draft("ORDER_FULL_AMOUNT_REWARD", "满" + plain(threshold) + "元送" + plain(amount) + m.group(3), rule);
    }

    private static Draft parseOrderReward(String t) {
        boolean context = t.contains("消费") || t.contains("下单") || t.contains("支付") || t.contains("每元") || t.contains("每1元");
        if (!context) return null;
        Integer pts = intBy(t, "(?:送|得|赠)\\s*" + NUM + "\\s*(?:个)?积分");
        Integer grw = intBy(t, "(?:送|得|赠)\\s*" + NUM + "\\s*(?:点|个)?成长值");
        if (pts == null && grw == null) {
            if (t.contains("成长值")) grw = 1;
            else if (t.contains("积分")) pts = 1;
        }
        if (pts == null && grw == null) return null;
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("pointsPerYuan", pts == null ? 0 : pts);
        rule.put("growthPerYuan", grw == null ? 0 : grw);
        String n = "消费每1元送";
        if (pts != null) n += pts + "积分";
        if (pts != null && grw != null) n += "、";
        if (grw != null) n += grw + "成长值";
        return draft("ORDER_REWARD", n, rule);
    }

    private static Draft parseItemDiscount(String t) {
        Pattern p = Pattern.compile("(?:全场|全部商品|所有商品|商品|菜品)?\\s*(?:打|享)?\\s*" + NUM + "\\s*折");
        Matcher m = p.matcher(t);
        if (!m.find()) return null;
        BigDecimal rate = rateOf(m.group(1));
        if (rate == null) return null;
        ObjectNode rule = MAPPER.createObjectNode();
        rule.put("discountRate", rate);
        return draft("ITEM_DISCOUNT", "全场" + fmtRate(rate) + "折", rule);
    }

    // ===================== 通用工具：数字 / 折扣 / 奖励 =====================

    private static Integer intBy(String t, String regex) {
        Matcher m = Pattern.compile(regex).matcher(t);
        if (!m.find()) return null;
        BigDecimal v = numOf(m.group(1));
        return v == null ? null : v.intValue();
    }

    private static BigDecimal numOf(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.matches("\\d+(?:\\.\\d+)?")) return new BigDecimal(s);
        try {
            return BigDecimal.valueOf(chineseToInt(s));
        } catch (Exception e) {
            return null;
        }
    }

    /** 简单中文数字（一~九千，支持"两""十""百""千"），如 一百二十 → 120、两千 → 2000。 */
    static int chineseToInt(String s) {
        int section = 0;
        int number = 0;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int d = digit(c);
            if (d >= 0) {
                number = d;
                any = true;
            } else if (c == '十') {
                section += (number == 0 ? 1 : number) * 10;
                number = 0;
                any = true;
            } else if (c == '百') {
                section += (number == 0 ? 1 : number) * 100;
                number = 0;
                any = true;
            } else if (c == '千') {
                section += (number == 0 ? 1 : number) * 1000;
                number = 0;
                any = true;
            } else if (c == '零' || c == '〇') {
                number = 0;
            } else {
                throw new IllegalArgumentException("非中文数字字符: " + c);
            }
        }
        if (!any) throw new IllegalArgumentException("空数字");
        return section + number;
    }

    private static int digit(char c) {
        switch (c) {
            case '零': case '〇': return 0;
            case '一': return 1;
            case '二': case '两': return 2;
            case '三': return 3;
            case '四': return 4;
            case '五': return 5;
            case '六': return 6;
            case '七': return 7;
            case '八': return 8;
            case '九': return 9;
            default: return -1;
        }
    }

    /** 折扣力度：8.5 / 85 / 0.85 / 八五 / 八 → 0.85 / 0.85 / 0.85 / 0.85 / 0.80。 */
    static BigDecimal rateOf(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (s.matches("\\d+(?:\\.\\d+)?")) {
            BigDecimal v = new BigDecimal(s);
            if (v.compareTo(BigDecimal.ONE) < 0) return v.setScale(2, RoundingMode.HALF_UP);
            if (v.compareTo(BigDecimal.TEN) >= 0) return v.divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            return v.divide(BigDecimal.TEN, 2, RoundingMode.HALF_UP);
        }
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '零' || c == '〇') continue;
            int d = digit(c);
            if (d < 0) return null;
            digits.append(d);
        }
        if (digits.length() == 0) return null;
        if (digits.length() == 1) return new BigDecimal("0." + digits);
        return new BigDecimal("0." + digits.substring(0, 2));
    }

    private static String fmtRate(BigDecimal rate) {
        BigDecimal v = rate.multiply(BigDecimal.TEN).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        return v.toPlainString();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static ArrayNode rewards(Integer points, Integer growth) {
        ArrayNode arr = MAPPER.createArrayNode();
        if (points != null) {
            ObjectNode p = arr.addObject();
            p.put("type", "POINT");
            p.put("points", points);
        }
        if (growth != null) {
            ObjectNode g = arr.addObject();
            g.put("type", "GROWTH");
            g.put("growth", growth);
        }
        return arr;
    }

    private static String rewardDesc(Integer points, Integer growth) {
        StringBuilder sb = new StringBuilder();
        if (points != null) sb.append(points).append("积分");
        if (growth != null) {
            if (sb.length() > 0) sb.append("和");
            sb.append(growth).append("成长值");
        }
        return sb.toString();
    }

    // ===================== 时间窗解析 =====================

    /**
     * 解析活动时间窗（默认：立即开始、7 天后 23:59:59 结束）。
     * 支持：今天/明天/后天/大后天、本周X/这周X/周X/下周X/下周、M月D日（到/至 M月D日）、D号、
     * 到/至 周X、本周末/周末、本月底/月底、持续N天/N天内、长期有效/永久。
     */
    public static LocalDateTime[] parseTimeRange(String raw, LocalDateTime now) {
        String t = raw == null ? "" : raw;
        LocalDate today = now.toLocalDate();
        LocalDateTime start = null;
        LocalDateTime end = null;

        // 明确日期（M月D日）优先
        List<LocalDate> mds = monthDays(t, today);
        if (mds.size() >= 2) {
            start = mds.get(0).atStartOfDay();
            end = mds.get(1).atTime(23, 59, 59);
        } else if (mds.size() == 1) {
            Matcher dm = Pattern.compile("(\\d{1,2})月(\\d{1,2})[日号]").matcher(t);
            boolean endOnly = dm.find() && precededByEndWord(t, dm.start());
            if (endOnly) end = mds.get(0).atTime(23, 59, 59);
            else start = mds.get(0).atStartOfDay();
        }

        // 相对日 / 星期
        Matcher wm = Pattern.compile("(下|这|本)?(?:周|星期|礼拜)([一二三四五六日天])").matcher(t);
        if (start == null && !wm.find()) {
            wm.reset();
            if (t.contains("明天")) {
                start = today.plusDays(1).atStartOfDay();
            } else if (t.contains("大后天")) {
                start = today.plusDays(3).atStartOfDay();
            } else if (t.contains("后天")) {
                start = today.plusDays(2).atStartOfDay();
            } else if (t.contains("今天")) {
                start = now.withNano(0);
            } else if (Pattern.compile("下(?:周|星期|礼拜)(?![一二三四五六日天])").matcher(t).find()) {
                LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(1);
                start = monday.atStartOfDay();
            }
        }
        if (start == null && wm.find(0)) {
            String prefix = wm.group(1);
            int day = weekdayNum(wm.group(2));
            LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            LocalDate d;
            if ("下".equals(prefix)) {
                d = monday.plusWeeks(1).plusDays(day - 1);
            } else if ("这".equals(prefix) || "本".equals(prefix)) {
                d = monday.plusDays(day - 1);
            } else {
                d = monday.plusDays(day - 1);
                if (d.isBefore(today)) d = d.plusWeeks(1);
            }
            start = d.atStartOfDay();
        }

        // 只有 D号
        if (start == null && end == null && mds.isEmpty()) {
            Matcher dm = Pattern.compile("(?<!\\d)(\\d{1,2})号").matcher(t);
            if (dm.find()) {
                int dom = Integer.parseInt(dm.group(1));
                LocalDate d = dateOfDay(today, dom);
                if (d != null) {
                    if (precededByEndWord(t, dm.start())) end = d.atTime(23, 59, 59);
                    else start = d.atStartOfDay();
                }
            }
        }

        // 开始时间缺省：立即开始
        if (start == null) start = now.withNano(0);
        LocalDate startDate = start.toLocalDate();

        // 结束时间
        if (end == null) {
            // 到/至 + 周X
            Matcher toWeek = Pattern.compile("(?:到|至)\\s*(?:周|星期|礼拜)?([一二三四五六日天])").matcher(t);
            if (toWeek.find()) {
                int day = weekdayNum(toWeek.group(1));
                LocalDate d = startDate.with(TemporalAdjusters.nextOrSame(dayOfWeek(day)));
                end = d.atTime(23, 59, 59);
            }
        }
        if (end == null && (t.contains("周末"))) {
            LocalDate d = startDate.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            end = d.atTime(23, 59, 59);
        }
        if (end == null && (t.contains("本周") || t.contains("这周"))) {
            LocalDate d = startDate.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            end = d.atTime(23, 59, 59);
        }
        if (end == null && (t.contains("月底") || t.contains("月末") || t.contains("本月"))) {
            LocalDate d = startDate.with(TemporalAdjusters.lastDayOfMonth());
            end = d.atTime(23, 59, 59);
        }
        if (end == null) {
            Matcher days = Pattern.compile("(" + NUM + ")\\s*天").matcher(t);
            if (days.find()) {
                BigDecimal n = numOf(days.group(1));
                if (n != null && n.intValue() >= 1) {
                    end = startDate.plusDays(n.intValue() - 1).atTime(23, 59, 59);
                }
            }
        }
        if (end == null && (t.contains("长期") || t.contains("永久"))) {
            end = startDate.plusYears(1).atTime(23, 59, 59);
        }
        if (end == null) {
            end = startDate.plusDays(7).atTime(23, 59, 59);
        }
        if (!end.isAfter(start)) {
            end = startDate.plusDays(7).atTime(23, 59, 59);
            if (!end.isAfter(start)) end = start.plusDays(1);
        }
        return new LocalDateTime[]{start, end};
    }

    private static List<LocalDate> monthDays(String t, LocalDate today) {
        List<LocalDate> out = new ArrayList<>();
        Matcher m = Pattern.compile("(\\d{1,2})月(\\d{1,2})[日号]").matcher(t);
        while (m.find()) {
            int month = Integer.parseInt(m.group(1));
            int day = Integer.parseInt(m.group(2));
            if (month < 1 || month > 12 || day < 1 || day > 31) continue;
            try {
                LocalDate d = LocalDate.of(today.getYear(), month, day);
                if (d.isBefore(today)) d = d.plusYears(1);
                out.add(d);
            } catch (Exception ignore) {
                // 非法日期（如 2月30日）忽略，后续走默认时间
            }
        }
        return out;
    }

    private static LocalDate dateOfDay(LocalDate today, int dom) {
        if (dom < 1 || dom > 31) return null;
        try {
            LocalDate d = today.withDayOfMonth(Math.min(dom, today.lengthOfMonth()));
            if (!d.isBefore(today)) return d;
            LocalDate next = today.plusMonths(1);
            if (dom > next.lengthOfMonth()) return null;
            return next.withDayOfMonth(dom);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean precededByEndWord(String t, int idx) {
        int from = Math.max(0, idx - 3);
        String before = t.substring(from, idx);
        return before.contains("到") || before.contains("至");
    }

    private static int weekdayNum(String s) {
        switch (s) {
            case "一": return 1;
            case "二": return 2;
            case "三": return 3;
            case "四": return 4;
            case "五": return 5;
            case "六": return 6;
            default: return 7;
        }
    }

    private static DayOfWeek dayOfWeek(int n) {
        return DayOfWeek.of(n == 7 ? 7 : n);
    }
}
