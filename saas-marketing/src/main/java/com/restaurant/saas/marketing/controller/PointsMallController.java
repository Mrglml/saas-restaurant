package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.OtherDtos;
import com.restaurant.saas.marketing.entity.MktActivityItem;
import com.restaurant.saas.marketing.service.PointsMallService;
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

/** 积分商城（mkt_activity type=POINTS_MALL）。 */
@RestController
@RequestMapping("/api/marketing/points-mall")
public class PointsMallController {

    private final PointsMallService pointsMallService;

    public PointsMallController(PointsMallService pointsMallService) {
        this.pointsMallService = pointsMallService;
    }

    @GetMapping("/items")
@RequiresPermission("marketing:points:list")
    public R<List<MktActivityItem>> list(@RequestParam(required = false) Long activityId) {
        return R.ok(pointsMallService.listItems(UserContextHolder.require(), activityId));
    }

    @PostMapping("/items")
@RequiresPermission("marketing:points:write")
    public R<MktActivityItem> add(@RequestParam(required = false) Long activityId,
                                  @RequestBody OtherDtos.PointsItemReq req) {
        return R.ok(pointsMallService.addItem(UserContextHolder.require(), activityId, req));
    }

    @PutMapping("/items/{id}")
@RequiresPermission("marketing:points:write")
    public R<MktActivityItem> update(@PathVariable("id") Long id, @RequestBody OtherDtos.PointsItemReq req) {
        return R.ok(pointsMallService.updateItem(UserContextHolder.require(), id, req));
    }

    @PostMapping("/exchanges")
@RequiresPermission("marketing:points:write")
    public R<OtherDtos.ExchangeVO> exchange(@RequestBody OtherDtos.ExchangeReq req) {
        return R.ok(pointsMallService.exchange(UserContextHolder.require(), req));
    }
}
