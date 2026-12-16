package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.restaurant.saas.common.enums.ActivityTypeEnum;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 活动 rule_json 按 activity_type 校验（docs/08 §7.2）；P2 玩法直接 40001。 */
@Service
public class ActivitySchemaValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> REWARD_TYPES = new HashSet<>(Arrays.asList(
            "NEW_MEMBER_GIFT", "OPEN_CARD_GIFT", "JOIN_MEMBER_GIFT", "SIGN_IN", "INVITE_TASK", "REVIEW_REWARD",
            "FESTIVAL_GIFT", "ORDER_REWARD", "ORDER_FULL_AMOUNT_REWARD", "ORDER_FULL_TIMES_REWARD",
            "MEMBER_LEVEL_SYSTEM", "MEMBER_AGENT", "CUSTOMER_CENTER_MARKETING"));

    public static boolean isRewardType(String type) {
        return REWARD_TYPES.contains(type);
    }

    public String validate(String typeCode, JsonNode input) {
        ActivityTypeEnum type;
        try {
            type = ActivityTypeEnum.valueOf(typeCode);
        } catch (Exception e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "未知活动类型: " + typeCode);
        }
        if (!type.isImplemented()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "玩法暂未开放: " + typeCode);
        }
        JsonNode rule = input == null ? MAPPER.createObjectNode() : input;
        if (!rule.isObject()) throw new BizException(ErrorCode.BAD_REQUEST, "ruleJson 必须为 JSON 对象");
        ObjectNode r = (ObjectNode) rule;

        switch (typeCode) {
            case "COUPON":
                validateCoupon(r);
                break;
            case "ORDER_FULL_REDUCE": {
                BigDecimal threshold = positive(r, "thresholdAmount");
                BigDecimal reduce = positive(r, "reduceAmount");
                if (reduce.compareTo(threshold) > 0) throw bad("reduceAmount 不能大于 thresholdAmount");
                break;
            }
            case "ORDER_FULL_DISCOUNT": {
                positive(r, "thresholdAmount");
                rate(r, "discountRate");
                break;
            }
            case "ORDER_FULL_GIFT":
            case "ORDER_FULL_AMOUNT_GIFT": {
                positive(r, "thresholdAmount");
                if (!hasArray(r, "giftItems") && !hasArray(r, "rewards")) {
                    throw bad("需配置 giftItems 或 rewards");
                }
                break;
            }
            case "ORDER_TIMES_GIFT": {
                positiveInt(r, "times");
                if (!hasArray(r, "giftItems")) throw bad("需配置 giftItems");
                break;
            }
            case "ITEM_DISCOUNT":
                rate(r, "discountRate");
                break;
            case "ITEM_SPECIAL_PRICE":
                // 价格写在 mkt_activity_item.activity_price，由 ActivityService 结合 items 校验
                break;
            case "ORDER_REWARD": {
                BigDecimal p = nonNeg(r, "pointsPerYuan");
                BigDecimal g = nonNeg(r, "growthPerYuan");
                if (p.signum() == 0 && g.signum() == 0) throw bad("pointsPerYuan 与 growthPerYuan 不能同时为 0");
                break;
            }
            case "QTY_BUNDLE_PRICE": {
                int qty = positiveInt(r, "qty");
                if (qty < 2) throw bad("qty 必须 >= 2");
                positive(r, "bundlePrice");
                break;
            }
            case "QTY_DISCOUNT": {
                int qty = positiveInt(r, "qty");
                if (qty < 2) throw bad("qty 必须 >= 2");
                rate(r, "discountRate");
                break;
            }
            case "QTY_REDUCE": {
                int qty = positiveInt(r, "qty");
                if (qty < 2) throw bad("qty 必须 >= 2");
                positive(r, "reduceAmount");
                break;
            }
            case "QTY_GIFT": {
                int qty = positiveInt(r, "qty");
                if (qty < 2) throw bad("qty 必须 >= 2");
                if (!hasArray(r, "giftItems")) throw bad("需配置 giftItems");
                break;
            }
            case "NTH_DISCOUNT": {
                int n = positiveInt(r, "n");
                if (n < 2) throw bad("n 必须 >= 2");
                rate(r, "discountRate");
                break;
            }
            case "NTH_REDUCE": {
                int n = positiveInt(r, "n");
                if (n < 2) throw bad("n 必须 >= 2");
                positive(r, "reduceAmount");
                break;
            }
            case "ORDER_FULL_AMOUNT_REWARD": {
                positive(r, "thresholdAmount");
                validateRewards(r.get("rewards"), false);
                break;
            }
            case "ORDER_FULL_TIMES_REWARD": {
                positiveInt(r, "times");
                validateRewards(r.get("rewards"), false);
                break;
            }
            case "PAY_IMMEDIATE_REDUCE": {
                BigDecimal min = nonNeg(r, "minAmount");
                BigDecimal reduce = positive(r, "reduceAmount");
                if (min.compareTo(reduce) < 0) throw bad("minAmount 不能小于 reduceAmount");
                break;
            }
            case "SECKILL": {
                if (r.has("perLimit")) {
                    int p = positiveInt(r, "perLimit");
                    if (p < 1) throw bad("perLimit 必须 >= 1");
                }
                break;
            }
            case "GROUP_BUY": {
                int team = positiveInt(r, "teamSize");
                if (team < 2) throw bad("teamSize 必须 >= 2");
                if (r.has("validMinutes")) positiveInt(r, "validMinutes");
                break;
            }
            case "TOPUP_FIXED_GIFT": {
                JsonNode tiers = r.get("tiers");
                if (tiers == null || !tiers.isArray() || tiers.size() == 0) throw bad("tiers 至少 1 个档位");
                for (JsonNode t : tiers) {
                    if (!t.isObject()) throw bad("tiers 元素必须为对象");
                    positive((ObjectNode) t, "payAmount");
                    if (t.has("giftAmount")) nonNeg((ObjectNode) t, "giftAmount");
                    if (t.has("giftPoints")) nonNeg((ObjectNode) t, "giftPoints");
                }
                break;
            }
            case "TOPUP_FULL_GIFT": {
                positive(r, "thresholdAmount");
                if (r.has("giftAmount")) nonNeg((ObjectNode) r, "giftAmount");
                if (r.has("giftPoints")) nonNeg((ObjectNode) r, "giftPoints");
                break;
            }
            case "COUPON_DIRECTED": {
                if (!r.hasNonNull("segmentId") && !r.hasNonNull("condition")) {
                    throw bad("segmentId 与 condition 至少填一个");
                }
                if (!r.hasNonNull("couponActivityId")) throw bad("couponActivityId 必填");
                break;
            }
            case "COUPON_PACK":
                if (r.has("perMemberLimit") && positiveInt(r, "perMemberLimit") < 1) throw bad("perMemberLimit 必须 >= 1");
                break;
            case "POINTS_MALL":
                break;
            case "FESTIVAL_GIFT": {
                if (!StringUtils.hasText(r.path("date").asText(""))) throw bad("date 必填（如 12-25）");
                validateRewards(r.get("rewards"), false);
                break;
            }
            default:
                if (isRewardType(typeCode)) {
                    validateRewardRule(typeCode, r);
                }
                // 其余 P1 玩法：保留 rule_json 透传（Handler TODO）
                break;
        }
        return rule.toString();
    }

    private void validateCoupon(ObjectNode r) {
        String couponType = r.path("couponType").asText("");
        String validType = r.path("validType").asText("DAYS_AFTER_GRANT");
        if (!Arrays.asList("FIXED", "PERCENT", "NO_THRESHOLD").contains(couponType)) {
            throw bad("couponType 仅支持 FIXED/PERCENT/NO_THRESHOLD");
        }
        if (!Arrays.asList("FIXED", "DAYS_AFTER_GRANT").contains(validType)) {
            throw bad("validType 仅支持 FIXED/DAYS_AFTER_GRANT");
        }
        if (r.has("perMemberLimit") && positiveInt(r, "perMemberLimit") < 1) throw bad("perMemberLimit 必须 >= 1");
        if (r.has("thresholdAmount")) nonNeg(r, "thresholdAmount");
        switch (couponType) {
            case "FIXED": {
                BigDecimal threshold = r.has("thresholdAmount") ? nonNeg(r, "thresholdAmount") : BigDecimal.ZERO;
                if (threshold.signum() <= 0) throw bad("FIXED 券 thresholdAmount 必须 > 0");
                BigDecimal amount = positive(r, "discountAmount");
                if (amount.compareTo(threshold) > 0) throw bad("discountAmount 不能大于 thresholdAmount");
                break;
            }
            case "NO_THRESHOLD":
                positive(r, "discountAmount");
                break;
            case "PERCENT":
                rate(r, "discountRate");
                break;
            default:
                break;
        }
        if ("DAYS_AFTER_GRANT".equals(validType)) {
            if (positiveInt(r, "validDays") < 1) throw bad("validDays 必须 >= 1");
        } else {
            if (!StringUtils.hasText(r.path("fixedFrom").asText("")) || !StringUtils.hasText(r.path("fixedTo").asText(""))) {
                throw bad("validType=FIXED 需 fixedFrom/fixedTo");
            }
        }
    }

    private void validateRewardRule(String typeCode, ObjectNode r) {
        String trigger = r.path("triggerEvent").asText("");
        if (!StringUtils.hasText(trigger)) throw bad("triggerEvent 必填");
        String expected = expectedTrigger(typeCode);
        if (expected != null && !expected.equals(trigger)) {
            throw bad("activity_type=" + typeCode + " 要求 triggerEvent=" + expected);
        }
        if (r.has("rewards")) validateRewards(r.get("rewards"), true);
    }

    private String expectedTrigger(String typeCode) {
        switch (typeCode) {
            case "NEW_MEMBER_GIFT": return "REGISTER";
            case "OPEN_CARD_GIFT": return "OPEN_CARD";
            case "JOIN_MEMBER_GIFT": return "JOIN_MEMBER";
            case "ORDER_REWARD": return "PAY_SUCCESS";
            case "ORDER_FULL_AMOUNT_REWARD": return "FULL_AMOUNT";
            case "ORDER_FULL_TIMES_REWARD": return "FULL_TIMES";
            case "INVITE_TASK": return "INVITE_REGISTER";
            case "REVIEW_REWARD": return "REVIEW";
            case "FESTIVAL_GIFT": return "FESTIVAL";
            case "SIGN_IN": return "SIGN_IN";
            default: return null;
        }
    }

    private void validateRewards(JsonNode rewards, boolean required) {
        if (rewards == null || !rewards.isArray() || rewards.size() == 0) {
            if (required) throw bad("rewards 至少 1 项");
            return;
        }
        for (JsonNode rw : rewards) {
            if (!rw.isObject()) throw bad("rewards 元素必须为对象");
            String type = rw.path("type").asText("");
            if (!Arrays.asList("COUPON", "POINT", "GROWTH").contains(type)) {
                throw bad("rewards.type 仅支持 COUPON/POINT/GROWTH");
            }
            if ("COUPON".equals(type)) {
                if (!rw.hasNonNull("activityId")) throw bad("券奖励需指定 activityId（券模板活动）");
                if (rw.has("qty") && rw.get("qty").asInt(1) < 1) throw bad("券奖励 qty 必须 >= 1");
            } else if ("POINT".equals(type)) {
                if (rw.path("points").asInt(0) <= 0) throw bad("积分奖励 points 必须 > 0");
            } else if ("GROWTH".equals(type)) {
                if (rw.path("growth").asInt(0) <= 0) throw bad("成长值奖励 growth 必须 > 0");
            }
        }
    }

    // ===================== JSON 校验工具 =====================

    private BigDecimal positive(ObjectNode node, String field) {
        BigDecimal v = nonNeg(node, field);
        if (v.signum() <= 0) throw bad(field + " 必须 > 0");
        return v;
    }

    private BigDecimal nonNeg(ObjectNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) throw bad(field + " 必填");
        BigDecimal d;
        try {
            d = v.isNumber() ? v.decimalValue() : new BigDecimal(v.asText().trim());
        } catch (Exception e) {
            throw bad(field + " 必须为数字");
        }
        if (d.scale() > 2) throw bad(field + " 最多两位小数");
        if (d.signum() < 0) throw bad(field + " 不能为负");
        return d;
    }

    private void rate(ObjectNode node, String field) {
        BigDecimal v = positive(node, field);
        if (v.compareTo(BigDecimal.ONE) >= 0) throw bad(field + " 必须小于 1（折扣率 0~1）");
    }

    private int positiveInt(ObjectNode node, String field) {
        JsonNode v = node.get(field);
        if (v == null || v.isNull()) throw bad(field + " 必填");
        int i;
        try {
            i = v.isNumber() ? v.asInt() : Integer.parseInt(v.asText().trim());
        } catch (Exception e) {
            throw bad(field + " 必须为整数");
        }
        if (i <= 0) throw bad(field + " 必须 > 0");
        return i;
    }

    private boolean hasArray(ObjectNode node, String field) {
        JsonNode v = node.get(field);
        return v != null && v.isArray() && v.size() > 0;
    }

    private BizException bad(String msg) {
        return new BizException(ErrorCode.BAD_REQUEST, msg);
    }

    public static List<JsonNode> array(JsonNode node, String field) {
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.has(field) && node.get(field).isArray()) {
            for (JsonNode n : node.get(field)) out.add(n);
        }
        return out;
    }
}
