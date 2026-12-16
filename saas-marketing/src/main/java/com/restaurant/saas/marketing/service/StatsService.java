package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.marketing.dto.OtherDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.entity.MktPointsExchange;
import com.restaurant.saas.marketing.entity.MktRewardRecord;
import com.restaurant.saas.marketing.mapper.MktActivityMapper;
import com.restaurant.saas.marketing.mapper.MktCouponInstanceMapper;
import com.restaurant.saas.marketing.mapper.MktPointsExchangeMapper;
import com.restaurant.saas.marketing.mapper.MktRewardRecordMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/** 活动效果统计（P1 简化版：券发放/核销、发奖成功/失败、兑换次数）。 */
@Service
public class StatsService {

    private final MktActivityMapper activityMapper;
    private final MktCouponInstanceMapper instanceMapper;
    private final MktRewardRecordMapper rewardMapper;
    private final MktPointsExchangeMapper exchangeMapper;

    public StatsService(MktActivityMapper activityMapper, MktCouponInstanceMapper instanceMapper,
                        MktRewardRecordMapper rewardMapper, MktPointsExchangeMapper exchangeMapper) {
        this.activityMapper = activityMapper;
        this.instanceMapper = instanceMapper;
        this.rewardMapper = rewardMapper;
        this.exchangeMapper = exchangeMapper;
    }

    public List<OtherDtos.ActivityStatsVO> stats(UserContext ctx, Long activityId) {
        LambdaQueryWrapper<MktActivity> qw = new LambdaQueryWrapper<MktActivity>()
                .eq(MktActivity::getTenantId, ctx.getTenantId())
                .orderByDesc(MktActivity::getId)
                .last("LIMIT 100");
        if (activityId != null) qw.eq(MktActivity::getId, activityId);
        List<MktActivity> acts = activityMapper.selectList(qw);
        List<OtherDtos.ActivityStatsVO> list = new ArrayList<>();
        for (MktActivity a : acts) {
            OtherDtos.ActivityStatsVO vo = new OtherDtos.ActivityStatsVO();
            vo.setActivityId(a.getId());
            vo.setName(a.getName());
            vo.setActivityType(a.getActivityType());
            vo.setStatus(a.getStatus());
            vo.setQuotaTotal(a.getQuotaTotal() == null ? 0 : a.getQuotaTotal());
            vo.setQuotaUsed(a.getQuotaUsed() == null ? 0 : a.getQuotaUsed());
            vo.setCouponGranted(count(instanceMapper.selectCount(new LambdaQueryWrapper<MktCouponInstance>()
                    .eq(MktCouponInstance::getTenantId, ctx.getTenantId())
                    .eq(MktCouponInstance::getActivityId, a.getId()))));
            vo.setCouponUsed(count(instanceMapper.selectCount(new LambdaQueryWrapper<MktCouponInstance>()
                    .eq(MktCouponInstance::getTenantId, ctx.getTenantId())
                    .eq(MktCouponInstance::getActivityId, a.getId())
                    .eq(MktCouponInstance::getStatus, "USED"))));
            vo.setRewardSuccess(count(rewardMapper.selectCount(new LambdaQueryWrapper<MktRewardRecord>()
                    .eq(MktRewardRecord::getTenantId, ctx.getTenantId())
                    .eq(MktRewardRecord::getActivityId, a.getId())
                    .eq(MktRewardRecord::getStatus, "SUCCESS"))));
            vo.setRewardFailed(count(rewardMapper.selectCount(new LambdaQueryWrapper<MktRewardRecord>()
                    .eq(MktRewardRecord::getTenantId, ctx.getTenantId())
                    .eq(MktRewardRecord::getActivityId, a.getId())
                    .eq(MktRewardRecord::getStatus, "FAILED"))));
            vo.setExchangeCount(count(exchangeMapper.selectCount(new LambdaQueryWrapper<MktPointsExchange>()
                    .eq(MktPointsExchange::getTenantId, ctx.getTenantId())
                    .eq(MktPointsExchange::getActivityId, a.getId()))));
            list.add(vo);
        }
        return list;
    }

    private int count(Integer c) {
        return c == null ? 0 : c;
    }
}
