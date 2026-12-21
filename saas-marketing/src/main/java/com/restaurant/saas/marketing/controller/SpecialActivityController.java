package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.service.ActivityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 交易型活动配置入口（内部统一转 mkt_activity + 子表）：秒杀 / 拼团。 */
@RestController
@RequestMapping("/api/marketing")
public class SpecialActivityController {

    private final ActivityService activityService;

    public SpecialActivityController(ActivityService activityService) {
        this.activityService = activityService;
    }

    // ===== 秒杀 =====

    @GetMapping("/seckill")
@RequiresPermission("marketing:seckill:list")
    public R<PageResult<ActivityDtos.ActivityVO>> seckillPage(@RequestParam(defaultValue = "1") long pageNum,
                                                              @RequestParam(defaultValue = "10") long pageSize,
                                                              @RequestParam(required = false) String status) {
        return R.ok(activityService.page(UserContextHolder.require(), pageNum, pageSize, "SECKILL", status, null, null));
    }

    @PostMapping("/seckill")
@RequiresPermission("marketing:seckill:write")
    public R<ActivityDtos.ActivityVO> seckillCreate(@RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(activityService.create(UserContextHolder.require(), req, "SECKILL"));
    }

    @PutMapping("/seckill/{id}")
@RequiresPermission("marketing:seckill:write")
    public R<ActivityDtos.ActivityVO> seckillUpdate(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(updateTyped(id, req, "SECKILL"));
    }

    // ===== 拼团 =====

    @GetMapping("/group-buy")
@RequiresPermission("marketing:groupbuy:list")
    public R<PageResult<ActivityDtos.ActivityVO>> groupBuyPage(@RequestParam(defaultValue = "1") long pageNum,
                                                               @RequestParam(defaultValue = "10") long pageSize,
                                                               @RequestParam(required = false) String status) {
        return R.ok(activityService.page(UserContextHolder.require(), pageNum, pageSize, "GROUP_BUY", status, null, null));
    }

    @PostMapping("/group-buy")
@RequiresPermission("marketing:groupbuy:write")
    public R<ActivityDtos.ActivityVO> groupBuyCreate(@RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(activityService.create(UserContextHolder.require(), req, "GROUP_BUY"));
    }

    @PutMapping("/group-buy/{id}")
@RequiresPermission("marketing:groupbuy:write")
    public R<ActivityDtos.ActivityVO> groupBuyUpdate(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(updateTyped(id, req, "GROUP_BUY"));
    }

    private ActivityDtos.ActivityVO updateTyped(Long id, ActivityDtos.ActivityReq req, String type) {
        UserContext ctx = UserContextHolder.require();
        ActivityDtos.ActivityVO existing = activityService.get(ctx, id);
        if (!type.equals(existing.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "活动类型不是 " + type + ": " + id);
        }
        return activityService.update(ctx, id, req);
    }
}
