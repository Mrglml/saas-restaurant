package com.restaurant.saas.insight.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 经营参谋定时任务：
 * <ul>
 *   <li><b>每日自主巡检</b>（默认 08:30，可配 saas.insight.patrol.cron）：对所有开启巡检的订阅自动跑一次经营分析，
 *       命中异常写入 alerted=1 供页面提醒；</li>
 *   <li><b>执行效果复盘</b>（默认 08:45）：把到期（执行日 + insight.review-days）的成功执行记录自动复盘并落库。</li>
 * </ul>
 * 通过 saas.insight.patrol.enabled=false 可整体关闭（测试环境显式关闭，避免调度线程干扰）。
 */
@Component
public class InsightPatrolScheduler {

    private static final Logger log = LoggerFactory.getLogger(InsightPatrolScheduler.class);

    private final InsightPatrolService patrolService;
    private final InsightActionExecutionService executionService;

    @Value("${saas.insight.patrol.enabled:true}")
    private boolean enabled = true;

    public InsightPatrolScheduler(InsightPatrolService patrolService, InsightActionExecutionService executionService) {
        this.patrolService = patrolService;
        this.executionService = executionService;
    }

    @Scheduled(cron = "${saas.insight.patrol.cron:0 30 8 * * ?}", zone = "Asia/Shanghai")
    public void dailyPatrol() {
        if (!enabled) return;
        try {
            int processed = patrolService.patrolAll();
            log.info("[经营参谋] 定时巡检完成，本次处理 {} 个订阅", processed);
        } catch (Exception e) {
            log.warn("[经营参谋] 定时巡检任务异常: {}", e.getMessage());
        }
    }

    @Scheduled(cron = "${saas.insight.patrol.review-cron:0 45 8 * * ?}", zone = "Asia/Shanghai")
    public void dailyReview() {
        if (!enabled) return;
        try {
            int done = executionService.refreshDueReviews();
            if (done > 0) log.info("[经营参谋] 定时复盘完成 {} 条执行记录", done);
        } catch (Exception e) {
            log.warn("[经营参谋] 定时复盘任务异常: {}", e.getMessage());
        }
    }
}
