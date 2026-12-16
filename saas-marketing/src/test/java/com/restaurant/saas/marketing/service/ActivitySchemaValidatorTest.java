package com.restaurant.saas.marketing.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** 活动 rule_json 按活动类型校验（docs/08 §7.2）。纯单元测试，无 Spring 上下文。 */
class ActivitySchemaValidatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final ActivitySchemaValidator validator = new ActivitySchemaValidator();

    private JsonNode json(String s) throws Exception {
        return MAPPER.readTree(s);
    }

    private void ok(String type, String ruleJson) throws Exception {
        String normalized = validator.validate(type, json(ruleJson));
        assertThat(normalized).isNotNull();
    }

    private void bad(String type, String ruleJson, String msgPart) throws Exception {
        JsonNode node = json(ruleJson);
        BizException ex = catchThrowableOfType(() -> validator.validate(type, node), BizException.class);
        assertThat(ex).as("应校验失败: " + type + " " + ruleJson).isNotNull();
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        if (msgPart != null) assertThat(ex.getMessage()).contains(msgPart);
    }

    // ===================== 满减 / 满折 / 满赠 =====================

    @Test
    @DisplayName("ORDER_FULL_REDUCE：门槛与优惠必填且 <= 门槛")
    void fullReduce() throws Exception {
        ok("ORDER_FULL_REDUCE", "{\"thresholdAmount\":100,\"reduceAmount\":20}");
        ok("ORDER_FULL_REDUCE", "{\"thresholdAmount\":100,\"reduceAmount\":100}");
        bad("ORDER_FULL_REDUCE", "{\"thresholdAmount\":100,\"reduceAmount\":120}", "不能大于");
        bad("ORDER_FULL_REDUCE", "{\"thresholdAmount\":100}", "reduceAmount 必填");
        bad("ORDER_FULL_REDUCE", "{\"thresholdAmount\":0,\"reduceAmount\":10}", "必须 > 0");
        bad("ORDER_FULL_REDUCE", "{\"thresholdAmount\":100.123,\"reduceAmount\":10}", "最多两位小数");
        bad("ORDER_FULL_REDUCE", "{\"thresholdAmount\":-1,\"reduceAmount\":10}", "不能为负");
    }

    @Test
    @DisplayName("ORDER_FULL_DISCOUNT：折扣率必须在 (0,1) 内")
    void fullDiscount() throws Exception {
        ok("ORDER_FULL_DISCOUNT", "{\"thresholdAmount\":50,\"discountRate\":0.85}");
        bad("ORDER_FULL_DISCOUNT", "{\"thresholdAmount\":50,\"discountRate\":1}", "必须小于 1");
        bad("ORDER_FULL_DISCOUNT", "{\"thresholdAmount\":50,\"discountRate\":0}", "必须 > 0");
        bad("ORDER_FULL_DISCOUNT", "{\"thresholdAmount\":50}", "discountRate 必填");
    }

    @Test
    @DisplayName("ORDER_FULL_GIFT / ORDER_FULL_AMOUNT_GIFT：需配置 giftItems 或 rewards")
    void fullGift() throws Exception {
        ok("ORDER_FULL_GIFT", "{\"thresholdAmount\":50,\"giftItems\":[{\"productId\":1,\"qty\":1}]}");
        ok("ORDER_FULL_GIFT", "{\"thresholdAmount\":50,\"rewards\":[{\"type\":\"POINT\",\"points\":10}]}");
        ok("ORDER_FULL_AMOUNT_GIFT", "{\"thresholdAmount\":50,\"giftItems\":[{\"productId\":1}]}");
        bad("ORDER_FULL_GIFT", "{\"thresholdAmount\":50}", "giftItems 或 rewards");
        bad("ORDER_FULL_GIFT", "{\"thresholdAmount\":50,\"giftItems\":[]}", "giftItems 或 rewards");
    }

    // ===================== COUPON 券模板 =====================

    @Test
    @DisplayName("COUPON：三类券型 + 两种有效期")
    void couponTemplate() throws Exception {
        ok("COUPON", "{\"couponType\":\"FIXED\",\"thresholdAmount\":100,\"discountAmount\":20,\"validType\":\"DAYS_AFTER_GRANT\",\"validDays\":7}");
        ok("COUPON", "{\"couponType\":\"NO_THRESHOLD\",\"discountAmount\":5,\"validType\":\"FIXED\",\"fixedFrom\":\"2026-12-01 00:00:00\",\"fixedTo\":\"2026-12-31 23:59:59\"}");
        ok("COUPON", "{\"couponType\":\"PERCENT\",\"thresholdAmount\":50,\"discountRate\":0.9,\"perMemberLimit\":1,\"validDays\":7}");
        bad("COUPON", "{\"couponType\":\"FIXED\",\"thresholdAmount\":0,\"discountAmount\":20}", "thresholdAmount 必须 > 0");
        bad("COUPON", "{\"couponType\":\"FIXED\",\"thresholdAmount\":10,\"discountAmount\":20}", "discountAmount 不能大于");
        bad("COUPON", "{\"couponType\":\"NO_THRESHOLD\"}", "discountAmount 必填");
        bad("COUPON", "{\"couponType\":\"PERCENT\",\"discountRate\":1}", "必须小于 1");
        bad("COUPON", "{\"couponType\":\"CASH\"}", "couponType 仅支持");
        bad("COUPON", "{\"couponType\":\"NO_THRESHOLD\",\"discountAmount\":5,\"validType\":\"DAYS_AFTER_GRANT\"}", "validDays 必填");
        bad("COUPON", "{\"couponType\":\"NO_THRESHOLD\",\"discountAmount\":5,\"validType\":\"FIXED\",\"fixedFrom\":\"2026-12-01\"}", "fixedFrom/fixedTo");
        bad("COUPON", "{\"couponType\":\"NO_THRESHOLD\",\"discountAmount\":5,\"validType\":\"FIXED\",\"fixedFrom\":\"a\",\"fixedTo\":\"b\",\"perMemberLimit\":0}", "perMemberLimit 必须 > 0");
    }

    // ===================== 商品 / 满量 / 第 N 件 =====================

    @Test
    @DisplayName("商品折扣与满量/第 N 件：qty、n 至少 2")
    void itemAndQtyRules() throws Exception {
        ok("ITEM_DISCOUNT", "{\"discountRate\":0.8}");
        ok("ITEM_SPECIAL_PRICE", "{}");
        bad("ITEM_DISCOUNT", "{\"discountRate\":1.2}", "必须小于 1");

        ok("QTY_BUNDLE_PRICE", "{\"qty\":2,\"bundlePrice\":30}");
        bad("QTY_BUNDLE_PRICE", "{\"qty\":1,\"bundlePrice\":30}", "qty 必须 >= 2");
        bad("QTY_BUNDLE_PRICE", "{\"qty\":2}", "bundlePrice 必填");

        ok("QTY_DISCOUNT", "{\"qty\":3,\"discountRate\":0.8}");
        bad("QTY_DISCOUNT", "{\"qty\":3,\"discountRate\":1}", "必须小于 1");

        ok("QTY_REDUCE", "{\"qty\":2,\"reduceAmount\":5}");
        bad("QTY_REDUCE", "{\"qty\":2,\"reduceAmount\":-5}", "不能为负");

        ok("QTY_GIFT", "{\"qty\":2,\"giftItems\":[{\"productId\":1}]}");
        bad("QTY_GIFT", "{\"qty\":2}", "giftItems");

        ok("NTH_DISCOUNT", "{\"n\":2,\"discountRate\":0.5}");
        bad("NTH_DISCOUNT", "{\"n\":1,\"discountRate\":0.5}", "n 必须 >= 2");
        ok("NTH_REDUCE", "{\"n\":3,\"reduceAmount\":10}");
        bad("NTH_REDUCE", "{\"n\":0,\"reduceAmount\":10}", "必须 > 0");
    }

    // ===================== P1 营销玩法 =====================

    @Test
    @DisplayName("秒杀 / 拼团 / 充值 / 定向发券 / 券包 / 积分商城")
    void p1MarketingRules() throws Exception {
        ok("SECKILL", "{}");
        ok("SECKILL", "{\"perLimit\":1}");
        bad("SECKILL", "{\"perLimit\":0}", "perLimit 必须 > 0");

        ok("GROUP_BUY", "{\"teamSize\":3,\"validMinutes\":30}");
        bad("GROUP_BUY", "{\"teamSize\":1}", "teamSize 必须 >= 2");
        bad("GROUP_BUY", "{\"teamSize\":3,\"validMinutes\":0}", "必须 > 0");

        ok("TOPUP_FIXED_GIFT", "{\"tiers\":[{\"payAmount\":100,\"giftAmount\":10,\"giftPoints\":100}]}");
        bad("TOPUP_FIXED_GIFT", "{}", "tiers 至少 1 个档位");
        bad("TOPUP_FIXED_GIFT", "{\"tiers\":[{\"payAmount\":100,\"giftAmount\":-1}]}", "不能为负");
        ok("TOPUP_FULL_GIFT", "{\"thresholdAmount\":200,\"giftAmount\":20}");
        bad("TOPUP_FULL_GIFT", "{\"thresholdAmount\":200,\"giftPoints\":-1}", "不能为负");

        ok("COUPON_DIRECTED", "{\"segmentId\":1,\"couponActivityId\":2}");
        ok("COUPON_DIRECTED", "{\"condition\":{\"tierNo\":2},\"couponActivityId\":2}");
        bad("COUPON_DIRECTED", "{\"couponActivityId\":2}", "segmentId 与 condition");
        bad("COUPON_DIRECTED", "{\"segmentId\":1}", "couponActivityId 必填");

        ok("COUPON_PACK", "{}");
        bad("COUPON_PACK", "{\"perMemberLimit\":0}", "perMemberLimit 必须 > 0");
        ok("POINTS_MALL", "{}");

        ok("ORDER_REWARD", "{\"pointsPerYuan\":1,\"growthPerYuan\":1}");
        ok("ORDER_REWARD", "{\"pointsPerYuan\":0,\"growthPerYuan\":2}");
        bad("ORDER_REWARD", "{\"pointsPerYuan\":1}", "growthPerYuan 必填");
        bad("ORDER_REWARD", "{\"pointsPerYuan\":0,\"growthPerYuan\":0}", "不能同时为 0");

        ok("ORDER_TIMES_GIFT", "{\"times\":2,\"giftItems\":[{\"productId\":1}]}");
        bad("ORDER_TIMES_GIFT", "{\"times\":2}", "giftItems");

        ok("PAY_IMMEDIATE_REDUCE", "{\"minAmount\":50,\"reduceAmount\":5}");
        bad("PAY_IMMEDIATE_REDUCE", "{\"minAmount\":3,\"reduceAmount\":5}", "minAmount 不能小于");
    }

    // ===================== 发奖型 / 触发事件 / 奖励项 =====================

    @Test
    @DisplayName("发奖型活动：triggerEvent 必须与活动类型匹配，rewards 至少 1 项")
    void rewardTypesTriggerEvent() throws Exception {
        ok("NEW_MEMBER_GIFT", "{\"triggerEvent\":\"REGISTER\",\"rewards\":[{\"type\":\"POINT\",\"points\":10}]}");
        ok("OPEN_CARD_GIFT", "{\"triggerEvent\":\"OPEN_CARD\",\"rewards\":[{\"type\":\"GROWTH\",\"growth\":50}]}");
        ok("ORDER_FULL_AMOUNT_REWARD", "{\"triggerEvent\":\"FULL_AMOUNT\",\"thresholdAmount\":100,\"rewards\":[{\"type\":\"COUPON\",\"activityId\":9,\"qty\":2}]}");
        ok("ORDER_FULL_TIMES_REWARD", "{\"triggerEvent\":\"FULL_TIMES\",\"times\":3}");
        bad("NEW_MEMBER_GIFT", "{\"triggerEvent\":\"PAY_SUCCESS\"}", "要求 triggerEvent=REGISTER");
        bad("NEW_MEMBER_GIFT", "{}", "triggerEvent 必填");
        bad("NEW_MEMBER_GIFT", "{\"triggerEvent\":\"REGISTER\",\"rewards\":[]}", "rewards 至少 1 项");
        bad("ORDER_FULL_AMOUNT_REWARD", "{\"triggerEvent\":\"FULL_AMOUNT\",\"rewards\":[{\"type\":\"POINT\",\"points\":1}]}", "thresholdAmount 必填");
        bad("ORDER_FULL_TIMES_REWARD", "{\"triggerEvent\":\"FULL_TIMES\"}", "times 必填");

        ok("SIGN_IN", "{\"triggerEvent\":\"SIGN_IN\"}");
        bad("SIGN_IN", "{\"triggerEvent\":\"REVIEW\"}", "要求 triggerEvent=SIGN_IN");

        ok("FESTIVAL_GIFT", "{\"triggerEvent\":\"FESTIVAL\",\"date\":\"12-25\",\"rewards\":[{\"type\":\"POINT\",\"points\":20}]}");
        bad("FESTIVAL_GIFT", "{\"triggerEvent\":\"FESTIVAL\"}", "date 必填");
        bad("FESTIVAL_GIFT", "{\"triggerEvent\":\"FESTIVAL\",\"date\":\"12-25\",\"rewards\":[{\"type\":\"POINT\",\"points\":0}]}", "积分奖励 points 必须 > 0");
    }

    @Test
    @DisplayName("rewards 项校验：COUPON 需 activityId、POINT 需 points>0、GROWTH 需 growth>0")
    void rewardItemValidation() throws Exception {
        String tpl = "{\"triggerEvent\":\"REVIEW\",\"rewards\":[%s]}";
        ok("REVIEW_REWARD", String.format(tpl, "{\"type\":\"COUPON\",\"activityId\":1}"));
        ok("REVIEW_REWARD", String.format(tpl, "{\"type\":\"POINT\",\"points\":1}"));
        bad("REVIEW_REWARD", String.format(tpl, "{\"type\":\"COUPON\"}"), "需指定 activityId");
        bad("REVIEW_REWARD", String.format(tpl, "{\"type\":\"COUPON\",\"activityId\":1,\"qty\":0}"), "qty 必须 >= 1");
        bad("REVIEW_REWARD", String.format(tpl, "{\"type\":\"POINT\"}"), "points 必须 > 0");
        bad("REVIEW_REWARD", String.format(tpl, "{\"type\":\"GROWTH\"}"), "growth 必须 > 0");
        bad("REVIEW_REWARD", String.format(tpl, "{\"type\":\"CASH\",\"amount\":1}"), "rewards.type 仅支持");
        bad("REVIEW_REWARD", "{\"triggerEvent\":\"REVIEW\",\"rewards\":[\"bad\"]}", "rewards 元素必须为对象");
    }

    // ===================== 类型 / 结构 / 精度 =====================

    @Test
    @DisplayName("未知类型、P2 未开放玩法、ruleJson 非对象均返回 40001")
    void unknownOrP2OrNonObject() throws Exception {
        bad("NOT_EXISTS_TYPE", "{}", "未知活动类型");
        bad("COMBO_OFFER", "{}", "玩法暂未开放");
        bad("ORDER_FULL_EXCHANGE", "{}", "玩法暂未开放");
        BizException ex = catchThrowableOfType(() -> validator.validate("SECKILL", MAPPER.readTree("[1,2]")), BizException.class);
        assertThat(ex.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode());
        assertThat(ex.getMessage()).contains("ruleJson 必须为 JSON 对象");

        // ruleJson 为 null 时按空对象处理（SECKILL 允许空规则）
        assertThat(validator.validate("SECKILL", null)).isEqualTo("{}");

        // 数值字段为非法字符串
        bad("ORDER_FULL_REDUCE", "{\"thresholdAmount\":\"abc\",\"reduceAmount\":1}", "必须为数字");
    }

    @Test
    @DisplayName("isRewardType 识别 13 类发奖型活动")
    void rewardTypeRecognition() {
        assertThat(ActivitySchemaValidator.isRewardType("NEW_MEMBER_GIFT")).isTrue();
        assertThat(ActivitySchemaValidator.isRewardType("ORDER_FULL_TIMES_REWARD")).isTrue();
        assertThat(ActivitySchemaValidator.isRewardType("SIGN_IN")).isTrue();
        assertThat(ActivitySchemaValidator.isRewardType("COUPON")).isFalse();
        assertThat(ActivitySchemaValidator.isRewardType("ORDER_FULL_REDUCE")).isFalse();
    }
}
