package com.restaurant.saas.member.service;

import com.restaurant.saas.framework.redis.DistributedLock;
import com.restaurant.saas.member.dto.TagDtos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** AUTO 标签自动打标定时任务（默认每 5 分钟；可用 saas.member.tag-auto-enabled=false 关闭；多实例由分布式锁保证仅一个执行）。 */
@Component
public class TagAutoJob {

    private static final Logger log = LoggerFactory.getLogger(TagAutoJob.class);

    private final TagAutoService tagAutoService;

    @Autowired(required = false)
    private DistributedLock distributedLock;

    @Value("${saas.member.tag-auto-enabled:true}")
    private boolean enabled;

    public TagAutoJob(TagAutoService tagAutoService) {
        this.tagAutoService = tagAutoService;
    }

    @Scheduled(fixedDelayString = "${saas.member.tag-auto-interval-ms:300000}",
            initialDelayString = "${saas.member.tag-auto-initial-delay-ms:60000}")
    public void run() {
        if (!enabled) return;
        Runnable task = this::applyOnce;
        if (distributedLock == null) {
            task.run();
            return;
        }
        if (!distributedLock.runWithLock("tag-auto", 240000L, task)) {
            log.debug("AUTO 标签打标任务未获取到分布式锁，跳过本轮");
        }
    }

    private void applyOnce() {
        try {
            TagDtos.AutoRefreshVO r = tagAutoService.applyAllTenants();
            if (r.getTags() > 0 || r.getFailed() > 0) {
                log.info("AUTO 标签定时打标完成：tags={} matched={} added={} removed={} failed={}",
                        r.getTags(), r.getMatched(), r.getAdded(), r.getRemoved(), r.getFailed());
            }
        } catch (Exception e) {
            log.warn("AUTO 标签定时打标异常：{}", e.getMessage());
        }
    }
}
