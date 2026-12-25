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
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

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
        requireCampaign(ctx, id);
        return activityService.update(ctx, id, req);
    }

    public ActivityDtos.ActivityVO get(UserContext ctx, Long id) {
        requireCampaign(ctx, id);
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
        MktActivity a = requireCampaign(ctx, id);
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
        // 确认券模板存在且在当前操作人数据范围内
        MktActivity tpl = activityService.requireAccessible(ctx, couponActivityId);
        if (!"COUPON".equals(tpl.getActivityType())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "couponActivityId 必须指向 COUPON 券模板");
        }
        // 批次号精确到毫秒+随机后缀，避免同一秒内重复执行触发 uk_join_member(activity_id, member_id, biz_no) 冲突
        String batchNo = "CMP" + id + "-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS"))
                + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 4);
        CampaignDtos.ExecuteVO vo = new CampaignDtos.ExecuteVO();
        vo.setActivityId(id);
        List<Long> memberIds = fetchSegmentMembers(tenantId, segmentId, 2000);
        vo.setTotal(memberIds.size());
        // 目标会员 = 分群快照 ∩ 操作人数据范围 ∩ 活动适用范围；不满足的记 SKIPPED 不发券，total 仍以分群快照人数为基准
        Set<Long> allowedMemberIds = toSet(scopedMemberIds(ctx));
        Set<Long> activityMemberIds = toSet(activityScopeMemberIds(ctx, a));
        for (Long memberId : memberIds) {
            MktActivityJoin join = new MktActivityJoin();
            join.setTenantId(tenantId);
            join.setActivityId(id);
            join.setMemberId(memberId);
            join.setBizNo(batchNo);
            join.setCouponInstanceId(0L);
            join.setCreatedAt(LocalDateTime.now());
            try {
                String skipReason = null;
                if (allowedMemberIds != null && !allowedMemberIds.contains(memberId)) {
                    skipReason = "超出数据范围";
                } else if (activityMemberIds != null && !activityMemberIds.contains(memberId)) {
                    skipReason = "超出活动范围";
                } else if (skipGranted && hasGranted(tenantId, memberId, couponActivityId)) {
                    skipReason = "已持有该券模板的券";
                } else if (hasSentJoin(tenantId, id, memberId)) {
                    skipReason = "已执行过该成员（幂等跳过）";
                }
                if (skipReason != null) {
                    join.setStatus("SKIPPED");
                    join.setReason(skipReason);
                    saveJoin(join);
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
                saveJoin(join);
            } catch (Exception e) {
                log.error("campaign execute member error activityId={} memberId={}", id, memberId, e);
                join.setStatus("FAILED");
                join.setReason(truncate(e.getMessage() == null ? "执行异常" : e.getMessage(), 120));
                if (saveJoin(join)) vo.setFailed(vo.getFailed() + 1);
            }
        }
        return vo;
    }

    /**
     * 活动适用范围对应的会员 ID（null 表示不限）：
     * TENANT=租户全部；STORE=会员登记门店等于 scopeId；BRAND=会员品牌归属等于 scopeId；
     * CUSTOM 现模型仅在 scope_id 存单值（无跨店集合配置），按 scopeId 单店语义处理。
     */
    private List<Long> activityScopeMemberIds(UserContext ctx, MktActivity a) {
        String scopeType = a.getScopeType();
        if (scopeType == null || "TENANT".equalsIgnoreCase(scopeType)) return null;
        Long scopeId = a.getScopeId();
        if (scopeId == null || scopeId <= 0) return new ArrayList<>();
        try {
            if ("STORE".equalsIgnoreCase(scopeType) || "CUSTOM".equalsIgnoreCase(scopeType)) {
                List<Long> ids = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null,
                        new ArrayList<>(java.util.Collections.singletonList(scopeId)), 5000);
                return ids == null ? new ArrayList<>() : ids;
            }
            if ("BRAND".equalsIgnoreCase(scopeType)) {
                List<Long> ids = memberFeignClient.memberIdsByScope(ctx.getTenantId(), scopeId, null, 5000);
                return ids == null ? new ArrayList<>() : ids;
            }
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        return new ArrayList<>();
    }

    private static Set<Long> toSet(List<Long> ids) {
        return ids == null ? null : new HashSet<>(ids);
    }

    /** 当前操作人数据范围内的会员 ID（ALL 返回 null 表示不限）；用于过滤分群快照成员。 */
    private List<Long> scopedMemberIds(UserContext ctx) {
        String ds = ctx.getDataScope();
        if (ds == null || "ALL".equals(ds)) return null;
        try {
            if ("BRAND".equals(ds)) {
                if (ctx.getBrandId() == null) return new ArrayList<>();
                List<Long> ids = memberFeignClient.memberIdsByScope(ctx.getTenantId(), ctx.getBrandId(), null, 5000);
                return ids == null ? new ArrayList<>() : ids;
            }
            if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
                if (ctx.getStoreIds() == null || ctx.getStoreIds().isEmpty()) return new ArrayList<>();
                List<Long> ids = memberFeignClient.memberIdsByScope(ctx.getTenantId(), null, ctx.getStoreIds(), 5000);
                return ids == null ? new ArrayList<>() : ids;
            }
        } catch (Exception e) {
            throw FeignErrorUtil.toBiz(e);
        }
        return new ArrayList<>();
    }

    /** 明细落库：唯一键冲突（同批次同会员并发）按幂等跳过处理，不计失败、不中断批次。 */
    private boolean saveJoin(MktActivityJoin join) {
        try {
            joinMapper.insert(join);
            return true;
        } catch (DuplicateKeyException dup) {
            log.info("campaign join 明细已存在，幂等跳过 activityId={} memberId={} bizNo={}",
                    join.getActivityId(), join.getMemberId(), join.getBizNo());
            return false;
        }
    }

    private boolean hasSentJoin(Long tenantId, Long activityId, Long memberId) {
        Integer c = joinMapper.selectCount(new LambdaQueryWrapper<MktActivityJoin>()
                .eq(MktActivityJoin::getTenantId, tenantId)
                .eq(MktActivityJoin::getActivityId, activityId)
                .eq(MktActivityJoin::getMemberId, memberId)
                .eq(MktActivityJoin::getStatus, "SENT"));
        return c != null && c > 0;
    }

    public PageResult<MktActivityJoin> members(UserContext ctx, Long id, long pageNum, long pageSize, String status) {
        requireCampaign(ctx, id);
        long size = Math.min(Math.max(pageSize, 1), 100);
        // 明细按操作人数据范围收敛：STORE/CUSTOM 仅授权门店会员、BRAND 仅本品牌、ALL 全租户
        List<Long> allowed = scopedMemberIds(ctx);
        if (allowed != null && allowed.isEmpty()) return PageResult.of(0, new ArrayList<>());
        LambdaQueryWrapper<MktActivityJoin> qw = new LambdaQueryWrapper<MktActivityJoin>()
                .eq(MktActivityJoin::getTenantId, ctx.getTenantId())
                .eq(MktActivityJoin::getActivityId, id)
                .orderByDesc(MktActivityJoin::getId);
        if (allowed != null) qw.in(MktActivityJoin::getMemberId, allowed);
        if (StringUtils.hasText(status)) qw.eq(MktActivityJoin::getStatus, status);
        Page<MktActivityJoin> page = joinMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    // ===================== 工具 =====================

    private MktActivity requireCampaign(UserContext ctx, Long id) {
        MktActivity a = activityService.requireAccessible(ctx, id);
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
