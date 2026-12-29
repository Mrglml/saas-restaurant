package com.restaurant.saas.member.internal;

import com.restaurant.saas.api.marketing.MarketingApiDtos;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.member.dto.InternalDtos;
import com.restaurant.saas.member.dto.MemberDtos;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.dto.SegmentDtos;
import com.restaurant.saas.member.entity.MemSegment;
import com.restaurant.saas.member.service.MemberRuleService;
import com.restaurant.saas.member.service.MemberService;
import com.restaurant.saas.member.service.SegmentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 供 trade/marketing/pay 调用的内部接口（/internal/member/**，网关不转发）。 */
@RestController
@RequestMapping("/internal/member")
public class MemberInternalController {

    private final MemberRuleService ruleService;
    private final MemberService memberService;
    private final SegmentService segmentService;

    public MemberInternalController(MemberRuleService ruleService, MemberService memberService,
                                    SegmentService segmentService) {
        this.ruleService = ruleService;
        this.memberService = memberService;
        this.segmentService = segmentService;
    }

    @GetMapping("/rules/effective")
    public RuleDtos.EffectiveVO effective(@RequestParam Long tenantId,
                                          @RequestParam(required = false) Long storeId) {
        Map<String, RuleDtos.RuleItemVO> rules = ruleService.effectiveForTenant(tenantId, storeId);
        RuleDtos.EffectiveVO vo = new RuleDtos.EffectiveVO();
        vo.setStoreId(storeId);
        vo.setRules(new java.util.LinkedHashMap<>(rules));
        return vo;
    }

    @PostMapping("/members/register")
    public MemberDtos.MemberBriefVO register(@RequestBody InternalDtos.InternalRegisterReq req) {
        return memberService.register(req);
    }

    @GetMapping("/members/{id}")
    public MemberDtos.MemberBriefVO brief(@PathVariable("id") Long id, @RequestParam Long tenantId) {
        return memberService.brief(tenantId, id);
    }

    /** C 端扫码点餐手机号入会：手机号已存在时幂等返回并补全归属，不覆盖已有品牌/门店。 */
    @PostMapping("/c/join")
    public MemberDtos.MemberBriefVO customerJoin(@RequestBody com.restaurant.saas.api.member.MemberApiDtos.CustomerJoinReq req) {
        if (req == null) throw new BizException(com.restaurant.saas.common.result.ErrorCode.BAD_REQUEST, "请求体不能为空");
        return memberService.customerJoin(req.getTenantId(), req.getStoreId(), req.getPhone(), req.getName());
    }

    @GetMapping("/members/batch")
    public List<MemberDtos.MemberBriefVO> briefBatch(@RequestParam Long tenantId,
                                                     @RequestParam List<Long> ids) {
        return memberService.briefBatch(tenantId, ids);
    }

    @PostMapping("/rewards/base/revoke")
    public void revokeBaseRewards(@RequestBody MarketingApiDtos.RevokeReq req) {
        memberService.revokeBaseRewards(req);
    }

    @PostMapping("/points/check")
    public InternalDtos.PointsCheckVO pointsCheck(@RequestBody InternalDtos.PointsCheckReq req) {
        return memberService.pointsCheck(req);
    }

    @PostMapping("/points/deduct")
    public InternalDtos.PointsResultVO pointsDeduct(@RequestBody InternalDtos.InternalPointsReq req) {
        return memberService.pointsDeduct(req);
    }

    @PostMapping("/points/release")
    public InternalDtos.PointsResultVO pointsRelease(@RequestBody InternalDtos.InternalPointsReq req) {
        return memberService.pointsRelease(req);
    }

    @PostMapping("/points/add")
    public InternalDtos.PointsResultVO pointsAdd(@RequestBody InternalDtos.InternalPointsReq req) {
        return memberService.pointsAdd(req);
    }

    @PostMapping("/points/refund")
    public InternalDtos.PointsResultVO pointsRefund(@RequestBody InternalDtos.InternalPointsReq req) {
        return memberService.pointsRefund(req);
    }

    @PostMapping("/points/change")
    public InternalDtos.PointsResultVO pointsChange(@RequestBody InternalDtos.PointsChangeReq req) {
        return memberService.pointsChange(req);
    }

    @GetMapping("/members/ids")
    public List<Long> allMemberIds(@RequestParam Long tenantId,
                                   @RequestParam(defaultValue = "1000") int limit) {
        return memberService.allMemberIds(tenantId, limit);
    }

    @GetMapping("/members/scope-ids")
    public List<Long> scopeMemberIds(@RequestParam Long tenantId,
                                     @RequestParam(required = false) Long brandId,
                                     @RequestParam(required = false) List<Long> storeIds,
                                     @RequestParam(defaultValue = "5000") int limit) {
        return memberService.idsByScope(tenantId, brandId, storeIds, limit);
    }

    @PostMapping("/growth/add")
    public InternalDtos.GrowthResultVO growthAdd(@RequestBody InternalDtos.GrowthReq req) {
        return memberService.growthAdd(req);
    }

    @PostMapping("/growth/change")
    public InternalDtos.GrowthResultVO growthChange(@RequestBody InternalDtos.GrowthChangeReq req) {
        return memberService.growthChange(req);
    }

    @PostMapping("/balance/add")
    public InternalDtos.BalanceResultVO balanceAdd(@RequestBody InternalDtos.BalanceReq req) {
        return memberService.balanceAdd(req);
    }

    @GetMapping("/topup/settlement")
    public InternalDtos.TopupSettlementVO topupSettlement(@RequestParam Long tenantId,
                                                          @RequestParam Long memberId,
                                                          @RequestParam String payNo) {
        return memberService.topupSettlement(tenantId, memberId, payNo);
    }

    @PostMapping("/segments/preview")
    public com.restaurant.saas.member.dto.SegmentDtos.PreviewVO segmentPreview(
            @RequestBody InternalDtos.SegmentPreviewReq req) {
        com.restaurant.saas.common.context.UserContext ctx = new com.restaurant.saas.common.context.UserContext();
        ctx.setTenantId(req.getTenantId());
        ctx.setUserId(0L);
        ctx.setDataScope("ALL");
        com.restaurant.saas.member.dto.SegmentDtos.PreviewReq pr = new com.restaurant.saas.member.dto.SegmentDtos.PreviewReq();
        pr.setSegmentId(req.getSegmentId());
        pr.setRuleJson(req.getRuleJson());
        return segmentService.preview(ctx, pr);
    }

    @GetMapping("/segments/{id}/members")
    public InternalDtos.SegmentMembersVO segmentMembers(@PathVariable("id") Long id,
                                                        @RequestParam Long tenantId,
                                                        @RequestParam(defaultValue = "1") int page,
                                                        @RequestParam(defaultValue = "50") int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 500);
        InternalDtos.SegmentMembersVO vo = new InternalDtos.SegmentMembersVO();
        vo.setTotal(segmentService.memberCount(tenantId, id));
        vo.setMemberIds(segmentService.memberIds(tenantId, id, (p - 1) * s, s));
        return vo;
    }

    /** 内部创建分群（默认立即刷新成员快照），供营销 Agent 一句话定向发券编排。 */
    @PostMapping("/segments")
    public InternalDtos.SegmentCreateVO createSegment(@RequestBody InternalDtos.SegmentCreateReq req) {
        if (req == null || req.getTenantId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "tenantId 必填");
        }
        String ds = req.getDataScope() == null || req.getDataScope().trim().isEmpty()
                ? "ALL" : req.getDataScope().trim().toUpperCase();
        UserContext ctx = new UserContext();
        ctx.setTenantId(req.getTenantId());
        ctx.setUserId(req.getOperatorId() == null ? 0L : req.getOperatorId());
        ctx.setDataScope(ds);
        ctx.setBrandId(req.getBrandId());
        ctx.setStoreIds(req.getStoreIds());
        SegmentDtos.SegmentReq sr = new SegmentDtos.SegmentReq();
        sr.setName(req.getName());
        sr.setRuleJson(req.getRuleJson());
        sr.setStatus(1);
        // 复用 SegmentService.requireSegmentManage：STORE/CUSTOM 创建租户级分群被拒 40301
        MemSegment seg = segmentService.create(ctx, sr);
        int count = 0;
        if (!Boolean.FALSE.equals(req.getRefresh())) {
            // 分群规则为租户级定义；BRAND 账号允许触发快照刷新（快照仍为租户级），精准营销执行侧按操作人范围过滤成员
            if ("BRAND".equals(ds)) ctx.setDataScope("ALL");
            count = segmentService.refresh(ctx, seg.getId());
        }
        InternalDtos.SegmentCreateVO vo = new InternalDtos.SegmentCreateVO();
        vo.setSegmentId(seg.getId());
        vo.setCount(count);
        return vo;
    }

    @PostMapping("/segments/{id}/refresh")
    public Integer refreshSegment(@PathVariable("id") Long id, @RequestParam Long tenantId) {
        UserContext ctx = new UserContext();
        ctx.setTenantId(tenantId);
        ctx.setUserId(0L);
        ctx.setDataScope("ALL");
        return segmentService.refresh(ctx, id);
    }
}
