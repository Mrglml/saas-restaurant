package com.restaurant.saas.marketing.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.api.member.MemberApiDtos;
import com.restaurant.saas.api.member.MemberFeignClient;
import com.restaurant.saas.api.support.FeignErrorUtil;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.marketing.dto.ActivityDtos;
import com.restaurant.saas.marketing.dto.CampaignDtos;
import com.restaurant.saas.marketing.entity.MktActivity;
import com.restaurant.saas.marketing.entity.MktActivityJoin;
import com.restaurant.saas.marketing.entity.MktCouponInstance;
import com.restaurant.saas.marketing.mapper.MktActivityJoinMapper;
import com.restaurant.saas.marketing.mapper.MktCouponInstanceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** 精准营销（mkt_activity type=COUPON_DIRECTED）：圈人预览 → 分批发券 → mkt_activity_join 执行明细。 */
@Service
public class CampaignService {
    private static final Logger log = LoggerFactory.getLogger(CampaignService.class);

    private final ActivityService activityService;
    private final CouponService couponService;
    private final MemberFeignClient memberFeignClient;
    private final MktActivityJoinMapper joinMapper;
    private final MktCouponInstanceMapper instanceMapper;

    public CampaignService(ActivityService activityService, CouponService couponService,
                           MemberFeignClient memberFeignClient, MktActivityJoinMapper joinMapper,
                           MktCouponInstanceMapper instanceMapper) {
        this.activityService = activityService;
        this.couponService = couponService;
        this.memberFeignClient = memberFeignClient;
        this.joinMapper = joinMapper;
        this.instanceMapper = instanceMapper;
    }

    public PageResult<ActivityDtos.ActivityVO> page(UserContext ctx, long pageNum, long pageSize, String status) {
        return activityService.page(ctx, pageNum, pageSize, "COUPON_DIRECTED", status, null, null);
    }

    public ActivityDtos.ActivityVO create(UserContext ctx, ActivityDtos.ActivityReq req) {
        return activityService.create(ctx, req, "COUPON_DIRECTED");
    }

    public ActivityDtos.ActivityVO update(UserContext ctx, Long id, ActivityDtos.ActivityReq req) {
        requireCampaign(ctx.getTenantId(), id);
        return activityService.update(ctx, id, req);
    }

    public ActivityDtos.ActivityVO get(UserContext ctx, Long id) {
        requireCampaign(ctx.getTenantId(), id);
        return activityService.get(ctx, id);
    }

    public CampaignDtos.PreviewVO preview(UserContext ctx, CampaignDtos.PreviewReq req) {
        if (req == null || (req.getSegmentId() == null && req.getRuleJson() == null)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "segmentId 与 ruleJson 至少传一个");
        }
        try {
            if (req.getSegmentId() != null) {
                MemberApiDtos.SegmentPreviewReq pr = new MemberApiDtos.SegmentPreviewReq();
                pr.setTenantId(ctx.getTenantId());
                pr.setSegmentId(req.getSegmentId());
                MemberApiDtos.SegmentPreviewResult r = memberFeignClient.segmentPreview(pr);
                return new CampaignDtos.PreviewVO(r == null || r.getCount() == null ? 0 : r.getCount(), true);
            }
            MemberApiDtos.SegmentPreviewReq pr = new MemberApiDtos.SegmentPreviewReq();
            pr.setTenantId(ctx.getTenantId());
            pr.setRuleJson(req.getRuleJson());
            MemberApiDtos.SegmentPreviewResult r = memberFeignClient.segmentPreview(pr);
            return new CampaignDtos.PreviewVO(r == null || r.getCount() == null ? 0 : r.getCount(), true);
        } catch (BizException e) {
            if (e.getCode() == ErrorCode.NOT_FOUND.getCode()) {
                return new CampaignDtos.PreviewVO(0, false);
            }
            if (e.getCode() == ErrorCode.BAD_REQUEST.getCode()) throw e;
            throw FeignErrorUtil.toBiz(e);
        } catch (Exception e) {
            BizException be = FeignErrorUtil.toBiz(e);
            if (be.getCode() == ErrorCode.NOT_FOUND.getCode()) {
                return new CampaignDtos.PreviewVO(0, false);
            }
            throw be;
        }
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.restaurant.saas.framework.redis.DistributedLock distributedLock;

    /** 精准营销执行（多实例分布式锁防重复发放：同活动同一时间仅一个执行者）。 */
    public CampaignDtos.ExecuteVO execute(UserContext ctx, Long id) {
        if (distributedLock == null) return doExecute(ctx, id);
        CampaignDtos.ExecuteVO vo = distributedLock.executeWithLock(
                "campaign-execute:" + ctx.getTenantId() + ":" + id, 180000L, () -> doExecute(ctx, id));
        if (vo == null) {
            throw new BizException(ErrorCode.STATE_CHANGED, "活动正在执行中，请稍后重试");
        }
        return vo;
    }

    private CampaignDtos.ExecuteVO doExecute(UserContext ctx, Long id) {
        Long tenantId = ctx.getTenantId();
        MktActivity a = requireCampaign(tenantId, id);
        if ("DISABLED".equals(a.getStatus()) || "EXPIRED".equals(a.getStatus())) {
            throw new BizException(ErrorCode.ACTIVITY_NOT_IN_TIME, "活动已停用/过期，无法执行");
        }
        JsonNode rule = activityService.parse(a.getRuleJson());
        Long couponActivityId = rule.path("couponActivityId").asLong(0);
        if (couponActivityId <= 0) throw new BizException(ErrorCode.BAD_REQUEST, "缺少 couponActivityId");
        int qty = Math.max(rule.path("qty").asInt(1), 1);
        boolean skipGranted = !rule.has("skipGranted") || rule.get("skipGranted").asBoolean(true);
        Long segmentId = rule.hasNonNull("segmentId") ? rule.get("segmentId").asLong() : null;
        if (segmentId == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "精准营销执行需在 ruleJson 配置 segmentId");
        }
        // 确认券模板存在
        MktActivity tpl = activityService.requireActivity(tenantId, couponActivityId);
        if (!"COUPON".equals(tpl.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "couponActivityId 必须指向 COUPON 券模板");
        }
        String batchNo = "CMP" + id + "-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        CampaignDtos.ExecuteVO vo = new CampaignDtos.ExecuteVO();
        vo.setActivityId(id);
        List<Long> memberIds = fetchSegmentMembers(tenantId, segmentId, 2000);
        vo.setTotal(memberIds.size());
        for (Long memberId : memberIds) {
            try {
                String skipReason = null;
                if (skipGranted && hasGranted(tenantId, memberId, couponActivityId)) {
                    skipReason = "已持有该券模板的券";
                }
                MktActivityJoin join = new MktActivityJoin();
                join.setTenantId(tenantId);
                join.setActivityId(id);
                join.setMemberId(memberId);
                join.setBizNo(batchNo);
                join.setCouponInstanceId(0L);
                join.setCreatedAt(LocalDateTime.now());
                if (skipReason != null) {
                    join.setStatus("SKIPPED");
                    join.setReason(skipReason);
                    joinMapper.insert(join);
                    vo.setSkipped(vo.getSkipped() + 1);
                    continue;
                }
                try {
                    if (qty <= 1) {
                        MarketingApiDtos.GrantResp g = couponService.grantOne(tenantId, couponActivityId, memberId,
                                "CAMPAIGN", batchNo, ctx.getUserId(), 1);
                        if (Boolean.TRUE.equals(g.getSkipped())) {
                            join.setStatus("SKIPPED");
                            join.setReason("已发放（幂等跳过）");
                            vo.setSkipped(vo.getSkipped() + 1);
                        } else {
                            join.setStatus("SENT");
                            join.setCouponInstanceId(g.getInstanceId() == null ? 0L : g.getInstanceId());
                            vo.setSent(vo.getSent() + 1);
                        }
                    } else {
                        // 一次发放多张：grantQty 逐张发（bizNo 追加 #1/#2...），明细记录首张实例 ID
                        List<MarketingApiDtos.GrantResp> grants = couponService.grantQty(tenantId, couponActivityId,
                                memberId, "CAMPAIGN", batchNo, ctx.getUserId(), qty);
                        boolean anySent = false;
                        Long firstInstanceId = 0L;
                        for (MarketingApiDtos.GrantResp g : grants) {
                            if (!Boolean.TRUE.equals(g.getSkipped())) {
                                anySent = true;
                                if (firstInstanceId == 0L && g.getInstanceId() != null) firstInstanceId = g.getInstanceId();
                            }
                        }
                        if (!anySent) {
                            join.setStatus("SKIPPED");
                            join.setReason("已发放（幂等跳过）");
                            vo.setSkipped(vo.getSkipped() + 1);
                        } else {
                            join.setStatus("SENT");
                            join.setCouponInstanceId(firstInstanceId);
                            vo.setSent(vo.getSent() + 1);
                        }
                    }
                } catch (BizException e) {
                    join.setStatus("FAILED");
                    join.setReason(truncate(e.getMessage(), 120));
                    vo.setFailed(vo.getFailed() + 1);
                }
                joinMapper.insert(join);
            } catch (Exception e) {
                log.error("campaign execute member error activityId={} memberId={}", id, memberId, e);
                vo.setFailed(vo.getFailed() + 1);
            }
        }
        return vo;
    }

    public PageResult<MktActivityJoin> members(UserContext ctx, Long id, long pageNum, long pageSize, String status) {
        requireCampaign(ctx.getTenantId(), id);
        long size = Math.min(Math.max(pageSize, 1), 100);
        LambdaQueryWrapper<MktActivityJoin> qw = new LambdaQueryWrapper<MktActivityJoin>()
                .eq(MktActivityJoin::getTenantId, ctx.getTenantId())
                .eq(MktActivityJoin::getActivityId, id)
                .orderByDesc(MktActivityJoin::getId);
        if (StringUtils.hasText(status)) qw.eq(MktActivityJoin::getStatus, status);
        Page<MktActivityJoin> page = joinMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    // ===================== 工具 =====================

    private MktActivity requireCampaign(Long tenantId, Long id) {
        MktActivity a = activityService.requireActivity(tenantId, id);
        if (!"COUPON_DIRECTED".equals(a.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不是精准营销活动: " + id);
        }
        return a;
    }

    private List<Long> fetchSegmentMembers(Long tenantId, Long segmentId, int cap) {
        List<Long> ids = new ArrayList<>();
        int size = 100;
        for (int page = 1; page <= 50; page++) {
            MemberApiDtos.SegmentMembers r;
            try {
                r = memberFeignClient.segmentMembers(segmentId, tenantId, page, size);
            } catch (Exception e) {
                if (e instanceof BizException) throw (BizException) e;
                throw FeignErrorUtil.toBiz(e);
            }
            if (r == null || r.getMemberIds() == null || r.getMemberIds().isEmpty()) break;
            ids.addAll(r.getMemberIds());
            if (r.getMemberIds().size() < size) break;
            if (ids.size() >= cap) break;
        }
        if (ids.size() > cap) ids = new ArrayList<>(ids.subList(0, cap));
        return ids;
    }

    private boolean hasGranted(Long tenantId, Long memberId, Long couponActivityId) {
        Integer c = instanceMapper.selectCount(new LambdaQueryWrapper<MktCouponInstance>()
                .eq(MktCouponInstance::getTenantId, tenantId)
                .eq(MktCouponInstance::getMemberId, memberId)
                .eq(MktCouponInstance::getActivityId, couponActivityId)
                .in(MktCouponInstance::getStatus, java.util.Arrays.asList("UNUSED", "LOCKED", "USED")));
        return c != null && c > 0;
    }

    private String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
