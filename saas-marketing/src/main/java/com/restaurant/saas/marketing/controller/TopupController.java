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

import java.util.Arrays;
import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 储值充值优惠规则（mkt_activity TOPUP_FIXED_GIFT / TOPUP_FULL_GIFT）。 */
@RestController
@RequestMapping("/api/marketing/topup-rules")
public class TopupController {

    private static final List<String> TYPES = Arrays.asList("TOPUP_FIXED_GIFT", "TOPUP_FULL_GIFT");
    private final ActivityService activityService;

    public TopupController(ActivityService activityService) {
        this.activityService = activityService;
    }

    @GetMapping
@RequiresPermission("marketing:topup:list")
    public R<PageResult<ActivityDtos.ActivityVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                       @RequestParam(defaultValue = "10") long pageSize,
                                                       @RequestParam(required = false) String status) {
        return R.ok(activityService.pageByTypes(UserContextHolder.require(), pageNum, pageSize, TYPES, status, null));
    }

    @PostMapping
@RequiresPermission("marketing:topup:write")
    public R<ActivityDtos.ActivityVO> create(@RequestBody ActivityDtos.ActivityReq req) {
        String type = req == null ? null : req.getActivityType();
        if (type == null || !TYPES.contains(type)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "activityType 仅支持 TOPUP_FIXED_GIFT / TOPUP_FULL_GIFT");
        }
        return R.ok(activityService.create(UserContextHolder.require(), req, null));
    }

    @PutMapping("/{id}")
@RequiresPermission("marketing:topup:write")
    public R<ActivityDtos.ActivityVO> update(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        UserContext ctx = UserContextHolder.require();
        ActivityDtos.ActivityVO existing = activityService.get(ctx, id);
        if (!TYPES.contains(existing.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该活动不是充值优惠规则: " + id);
        }
        return R.ok(activityService.update(ctx, id, req));
    }
}
