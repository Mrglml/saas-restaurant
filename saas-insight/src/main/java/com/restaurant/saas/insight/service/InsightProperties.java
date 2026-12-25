package com.restaurant.saas.insight.service;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 经营参谋配置：沉睡会员天数 + 规则诊断阈值（全部可配，诊断不靠模型拍脑袋）。
 * 配置前缀 saas.insight.*，环境变量见 application.yml。
 */
@Data
@Component
@ConfigurationProperties(prefix = "saas.insight")
public class InsightProperties {

    /** 沉睡会员判定：最近一次消费距今超过该天数（默认 30） */
    private int dormantDays = 30;

    /** 执行建议后的复盘等待天数：执行日 + N 天起可复盘（默认 3；配 0 可立即复盘用于演示） */
    private int reviewDays = 3;

    private Rules rules = new Rules();

    @Data
    public static class Rules {
        /** 复购率低于该值判为复购偏低（0~1，默认 0.25） */
        private double repeatRateMin = 0.25;
        /** 期内有消费会员数达到该样本量才评估复购（默认 5，避免小样本噪声） */
        private int minSamplePayingMembers = 5;
        /** 复购率环比下降达到该百分点判为复购下滑（默认 3.0） */
        private double repeatRateDropPct = 3.0;
        /** 营收环比变化率达到或低于该值判为营收下滑（%，默认 -10） */
        private double revenueDropPctMax = -10.0;
        /** 沉睡率高于该值判为老客流失风险（0~1，默认 0.20） */
        private double dormantRateMin = 0.20;
        /** 期内发券数达到该量才评估券核销率（默认 5，避免小样本噪声） */
        private int minGrantedForCoupon = 5;
        /** 券核销率低于该值判为核销偏低（0~1，默认 0.15） */
        private double couponUsedRateMin = 0.15;
        /** 在售商品数达到该量才评估动销率（默认 5） */
        private int minOnSaleProducts = 5;
        /** 动销率低于该值判为动销偏低（0~1，默认 0.50） */
        private double productSellThroughMin = 0.50;
        /** 最低门店营收 / 最高门店营收 低于该比例判为门店差距偏大（默认 0.50） */
        private double storeGapMinRatio = 0.50;
    }
}
