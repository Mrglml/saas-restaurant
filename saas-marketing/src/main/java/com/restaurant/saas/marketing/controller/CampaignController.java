package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CampaignDtos;
import com.restaurant.saas.marketing.entity.MktActivityJoin;
import com.restaurant.saas.marketing.service.CampaignService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 精准营销（mkt_activity type=COUPON_DIRECTED）。 */
@RestController
@RequestMapping("/api/marketing/campaigns")
public class CampaignController {

    private final CampaignService campaignService;

    public CampaignController(CampaignService campaignService) {
        this.campaignService = campaignService;
    }

    @GetMapping
    public R<PageResult<ActivityDtos.ActivityVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                       @RequestParam(defaultValue = "10") long pageSize,
                                                       @RequestParam(required = false) String status) {
        return R.ok(campaignService.page(UserContextHolder.require(), pageNum, pageSize, status));
    }

    @PostMapping
    public R<ActivityDtos.ActivityVO> create(@RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(campaignService.create(UserContextHolder.require(), req));
    }

    @GetMapping("/{id}")
    public R<ActivityDtos.ActivityVO> get(@PathVariable("id") Long id) {
        return R.ok(campaignService.get(UserContextHolder.require(), id));
    }

    @PutMapping("/{id}")
    public R<ActivityDtos.ActivityVO> update(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        return R.ok(campaignService.update(UserContextHolder.require(), id, req));
    }

    @PostMapping("/preview")
    public R<CampaignDtos.PreviewVO> preview(@RequestBody CampaignDtos.PreviewReq req) {
        return R.ok(campaignService.preview(UserContextHolder.require(), req));
    }

    @PostMapping("/{id}/execute")
    public R<CampaignDtos.ExecuteVO> execute(@PathVariable("id") Long id) {
        return R.ok(campaignService.execute(UserContextHolder.require(), id));
    }

    @GetMapping("/{id}/members")
    public R<PageResult<MktActivityJoin>> members(@PathVariable("id") Long id,
                                                  @RequestParam(defaultValue = "1") long pageNum,
                                                  @RequestParam(defaultValue = "10") long pageSize,
                                                  @RequestParam(required = false) String status) {
        return R.ok(campaignService.members(UserContextHolder.require(), id, pageNum, pageSize, status));
    }
}
