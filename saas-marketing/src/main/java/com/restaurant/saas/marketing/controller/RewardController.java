package com.restaurant.saas.marketing.controller;

import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.entity.MktRewardRecord;
import com.restaurant.saas.marketing.service.ActivitySchemaValidator;
import com.restaurant.saas.marketing.service.ActivityService;
import com.restaurant.saas.marketing.service.RewardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 奖励规则（mkt_activity 中奖励类玩法）与发奖记录。 */
@RestController
@RequestMapping("/api/marketing")
public class RewardController {

    private static final List<String> REWARD_TYPES = new ArrayList<>(Arrays.asList(
            "NEW_MEMBER_GIFT", "OPEN_CARD_GIFT", "JOIN_MEMBER_GIFT", "SIGN_IN", "INVITE_TASK", "REVIEW_REWARD",
            "FESTIVAL_GIFT", "ORDER_REWARD", "ORDER_FULL_AMOUNT_REWARD", "ORDER_FULL_TIMES_REWARD",
            "MEMBER_LEVEL_SYSTEM", "MEMBER_AGENT", "CUSTOMER_CENTER_MARKETING"));

    private final ActivityService activityService;
    private final RewardService rewardService;

    public RewardController(ActivityService activityService, RewardService rewardService) {
        this.activityService = activityService;
        this.rewardService = rewardService;
    }

    @GetMapping("/reward-rules")
@RequiresPermission("marketing:reward:list")
    public R<PageResult<ActivityDtos.ActivityVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                       @RequestParam(defaultValue = "10") long pageSize,
                                                       @RequestParam(required = false) String status,
                                                       @RequestParam(required = false) String keyword) {
        return R.ok(activityService.pageByTypes(UserContextHolder.require(), pageNum, pageSize,
                REWARD_TYPES, status, keyword));
    }

    @PostMapping("/reward-rules")
@RequiresPermission("marketing:reward:write")
    public R<ActivityDtos.ActivityVO> create(@RequestBody ActivityDtos.ActivityReq req) {
        if (req == null || !ActivitySchemaValidator.isRewardType(req.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "reward-rules 的 activityType 必须为奖励类玩法");
        }
        return R.ok(activityService.create(UserContextHolder.require(), req, null));
    }

    @PutMapping("/reward-rules/{id}")
@RequiresPermission("marketing:reward:write")
    public R<ActivityDtos.ActivityVO> update(@PathVariable("id") Long id, @RequestBody ActivityDtos.ActivityReq req) {
        UserContext ctx = UserContextHolder.require();
        ActivityDtos.ActivityVO existing = activityService.get(ctx, id);
        if (!ActivitySchemaValidator.isRewardType(existing.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "该活动不是奖励类规则: " + id);
        }
        return R.ok(activityService.update(ctx, id, req));
    }

    @GetMapping("/reward-records")
@RequiresPermission("marketing:reward:list")
    public R<PageResult<MktRewardRecord>> records(@RequestParam(defaultValue = "1") long pageNum,
                                                  @RequestParam(defaultValue = "10") long pageSize,
                                                  @RequestParam(required = false) Long memberId,
                                                  @RequestParam(required = false) Long activityId,
                                                  @RequestParam(required = false) String status) {
        return R.ok(rewardService.pageRecords(UserContextHolder.require(), pageNum, pageSize,
                memberId, activityId, status));
    }

    @PostMapping("/reward-records/{id}/retry")
@RequiresPermission("marketing:reward:write")
    public R<MktRewardRecord> retry(@PathVariable("id") Long id) {
        return R.ok(rewardService.retry(UserContextHolder.require(), id));
    }
}
