package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.entity.MktActivitySku;
import com.restaurant.saas.marketing.service.ActivityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 营销活动统一配置接口（mkt_activity 一张表 + items/skus 子表）。 */
@RestController
@RequestMapping("/api/marketing")
public class ActivityController {

    private final ActivityService activityService;

    public ActivityController(ActivityService activityService) {
        this.activityService = activityService;
    }

    @GetMapping("/activity-types")
@RequiresPermission("marketing:activity:list")
    public R<List<ActivityDtos.ActivityTypeVO>> activityTypes() {
        return R.ok(activityService.activityTypes());
    }

    @GetMapping("/activities")
@RequiresPermission("marketing:activity:list")
    public R<PageResult<ActivityDtos.ActivityVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                       @RequestParam(defaultValue = "10") long pageSize,
                                                       @RequestParam(required = false) String activityType,
                                                       @RequestParam(required = false) String status,
                                                       @RequestParam(required = false) String keyword,
                                                       @RequestParam(required = false) String scopeType) {
        return R.ok(activityService.page(UserContextHolder.require(), pageNum, pageSize,
                activityType, status, keyword, scopeType));
    }

    @PostMapping("/activities")
@RequiresPermission("marketing:activity:write")
    public R<ActivityDtos.ActivityVO> create(@RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(activityService.create(UserContextHolder.require(), req, null));
    }

    @GetMapping("/activities/{id}")
@RequiresPermission("marketing:activity:list")
    public R<ActivityDtos.ActivityVO> get(@PathVariable("id") Long id) {
        return R.ok(activityService.get(UserContextHolder.require(), id));
    }

    @PutMapping("/activities/{id}")
@RequiresPermission("marketing:activity:write")
    public R<ActivityDtos.ActivityVO> update(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(activityService.update(UserContextHolder.require(), id, req));
    }

    @PutMapping("/activities/{id}/status")
@RequiresPermission("marketing:activity:write")
    public R<ActivityDtos.ActivityVO> updateStatus(@PathVariable("id") Long id, @RequestBody ActivityDtos.StatusReq req) {
        return R.ok(activityService.updateStatus(UserContextHolder.require(), id, req == null ? null : req.getStatus()));
    }

    @GetMapping("/activities/{id}/items")
@RequiresPermission("marketing:activity:list")
    public R<List<MktActivityItem>> items(@PathVariable("id") Long id) {
        return R.ok(activityService.get(UserContextHolder.require(), id).getItems());
    }

    @PutMapping("/activities/{id}/items")
@RequiresPermission("marketing:activity:write")
    public R<ActivityDtos.ActivityVO> saveItems(@PathVariable("id") Long id, @RequestBody ActivityDtos.ItemsReq req) {
        return R.ok(activityService.saveItems(UserContextHolder.require(), id, req == null ? null : req.getItems()));
    }

    @GetMapping("/activities/{id}/skus")
@RequiresPermission("marketing:activity:list")
    public R<List<MktActivitySku>> skus(@PathVariable("id") Long id) {
        return R.ok(activityService.get(UserContextHolder.require(), id).getSkus());
    }

    @PutMapping("/activities/{id}/skus")
@RequiresPermission("marketing:activity:write")
    public R<ActivityDtos.ActivityVO> saveSkus(@PathVariable("id") Long id, @RequestBody ActivityDtos.SkusReq req) {
        return R.ok(activityService.saveSkus(UserContextHolder.require(), id, req == null ? null : req.getSkus()));
    }
}
