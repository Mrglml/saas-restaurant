package com.restaurant.saas.common.enums;

/**
 * 营销活动类型（与 docs/08-技术规格书.md §4.1 一致）。
 * 60 个玩法 + 1 个配置载体 COUPON（券模板），全部落 mkt_activity 一张表，用 activity_type 区分。
 * priority: P0 首期必做 / P1 二期 / P2 仅登记枚举（创建返回 40001）。
 */
public enum ActivityTypeEnum implements StringEnum {
    // ===== 消费有礼 / 满赠（11）=====
    ORDER_REWARD("消费有礼", "ORDER", "P0"),
    ORDER_FULL_AMOUNT_REWARD("满额送积分/券", "ORDER", "P1"),
    ORDER_FULL_TIMES_REWARD("满次送积分/券", "ORDER", "P1"),
    ORDER_FULL_EXCHANGE("满额换购", "ORDER", "P2"),
    ORDER_FULL_GIFT("满额赠礼", "ORDER", "P0"),
    ORDER_FULL_REDUCE("满额立减", "ORDER", "P0"),
    ORDER_FULL_DISCOUNT("满额打折", "ORDER", "P0"),
    ORDER_TIMES_GIFT("满次赠礼", "ORDER", "P1"),
    ORDER_FULL_AMOUNT_GIFT("满额赠商品", "ORDER", "P1"),
    ORDER_FULL_AMOUNT_EXCHANGE("满额加价换购", "ORDER", "P2"),
    ORDER_RED_PACKET("下单红包", "ORDER", "P2"),

    // ===== 商品满量促销（9）=====
    ITEM_DISCOUNT("商品折扣", "QTY", "P0"),
    ITEM_SPECIAL_PRICE("商品促销价", "QTY", "P0"),
    QTY_BUNDLE_PRICE("满量打包一口价", "QTY", "P1"),
    QTY_DISCOUNT("满量商品折扣", "QTY", "P1"),
    QTY_REDUCE("满量商品立减", "QTY", "P1"),
    QTY_GIFT("满量赠商品", "QTY", "P1"),
    QTY_EXCHANGE("满量换购", "QTY", "P2"),
    NTH_DISCOUNT("第N份折扣", "QTY", "P1"),
    NTH_REDUCE("第N份立减", "QTY", "P1"),

    // ===== 组合优惠（4）=====
    COMBO_OFFER("组合优惠", "COMBO", "P2"),
    COMBO_NTH_DISCOUNT("组合第N份折扣", "COMBO", "P2"),
    COMBO_EXCHANGE("组合换购", "COMBO", "P2"),
    COMBO_DISCOUNT("组合折扣", "COMBO", "P2"),

    // ===== 券类 / 定向（9）=====
    COUPON_DIRECTED("定向发券", "COUPON", "P0"),
    BI_MARKETING_COUPON("BI 营销券", "COUPON", "P2"),
    SCRM_COUPON("SCRM 券", "COUPON", "P2"),
    COUPON_PACK("优惠券礼包", "COUPON", "P1"),
    INVITE_SPLIT_COUPON("邀请裂变券", "COUPON", "P2"),
    MERCHANT_COUPON("商家券", "COUPON", "P2"),
    PAY_IMMEDIATE_REDUCE("支付立减", "COUPON", "P1"),
    COUPON_TRANSFER("券转赠", "COUPON", "P1"),
    STORE_PUSH("门店推送", "COUPON", "P2"),

    // ===== 互动 / 任务（15）=====
    SIGN_IN("签到", "INTERACT", "P1"),
    BROWSE_TASK("浏览任务", "INTERACT", "P2"),
    SHARE_TASK("分享任务", "INTERACT", "P2"),
    INVITE_TASK("邀请有礼", "INTERACT", "P1"),
    ASSIST_TASK("助力", "INTERACT", "P2"),
    SURVEY_TASK("问卷有礼", "INTERACT", "P2"),
    ACTIVITY_SIGNUP("活动报名", "INTERACT", "P2"),
    QUIZ_TASK("有奖问答", "INTERACT", "P2"),
    REVIEW_REWARD("评价有礼", "INTERACT", "P1"),
    FLIP_CARD_GAME("翻牌大作战", "INTERACT", "P2"),
    WECHAT_MINI_GAME("微信小游戏", "INTERACT", "P2"),
    AUCTION("拍卖", "INTERACT", "P2"),
    QUEUE_REWARD("等位有礼", "INTERACT", "P2"),
    ONE_YUAN_GIFT("一元购礼品", "INTERACT", "P2"),
    GREETING_CARD("贺卡送礼", "INTERACT", "P2"),

    // ===== 会员 / 储值 / 拉新（9）=====
    NEW_MEMBER_GIFT("新人有礼", "MEMBER", "P0"),
    OPEN_CARD_GIFT("开卡有礼", "MEMBER", "P0"),
    TOPUP_FULL_GIFT("充值满赠", "MEMBER", "P1"),
    TOPUP_FIXED_GIFT("充值固定档赠送", "MEMBER", "P1"),
    JOIN_MEMBER_GIFT("加入会员送礼", "MEMBER", "P0"),
    MEMBER_LEVEL_SYSTEM("会员体系", "MEMBER", "P0"),
    MEMBER_AGENT("会员代理", "MEMBER", "P2"),
    FESTIVAL_GIFT("节日有礼", "MEMBER", "P1"),
    CUSTOMER_CENTER_MARKETING("会员中心营销", "MEMBER", "P2"),

    // ===== 交易型（3）=====
    SECKILL("秒杀", "TRADE", "P1"),
    GROUP_BUY("拼团", "TRADE", "P1"),
    POINTS_MALL("积分商城", "TRADE", "P1"),

    // ===== 配置载体（1）：券模板 =====
    COUPON("优惠券模板", "COUPON", "P0");

    private final String desc;
    private final String category;
    private final String priority;

    ActivityTypeEnum(String desc, String category, String priority) {
        this.desc = desc;
        this.category = category;
        this.priority = priority;
    }

    @Override
    public String getCode() { return name(); }

    @Override
    public String getDesc() { return desc; }

    public String getCategory() { return category; }

    public String getPriority() { return priority; }

    /** P2 玩法仅登记枚举，创建接口返回 40001。 */
    public boolean isImplemented() { return !"P2".equals(priority); }
}
