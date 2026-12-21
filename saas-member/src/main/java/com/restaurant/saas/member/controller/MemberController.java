package com.restaurant.saas.member.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.member.dto.MemberDtos;
import com.restaurant.saas.member.dto.TagDtos;
import com.restaurant.saas.member.entity.MemBalanceLog;
import com.restaurant.saas.member.entity.MemPointLog;
import com.restaurant.saas.member.service.MemberService;
import com.restaurant.saas.member.service.TagService;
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

/** 会员管理：分页/详情/开卡/改资料/手工调积分/流水/打标。 */
@RestController
@RequestMapping("/api/member/members")
public class MemberController {

    private final MemberService memberService;
    private final TagService tagService;

    public MemberController(MemberService memberService, TagService tagService) {
        this.memberService = memberService;
        this.tagService = tagService;
    }

    @GetMapping
@RequiresPermission("member:member:list")
    public R<PageResult<MemberDtos.MemberVO>> page(@RequestParam(defaultValue = "1") long pageNum,
                                                   @RequestParam(defaultValue = "10") long pageSize,
                                                   @RequestParam(required = false) String keyword,
                                                   @RequestParam(required = false) Integer tierNo,
                                                   @RequestParam(required = false) Integer status) {
        return R.ok(memberService.page(UserContextHolder.require(), pageNum, pageSize, keyword, tierNo, status));
    }

    @PostMapping
@RequiresPermission("member:member:write")
    public R<MemberDtos.MemberDetailVO> create(@RequestBody MemberDtos.CreateMemberReq req) {
        return R.ok(memberService.create(UserContextHolder.require(), req));
    }

    /** 开卡入口：发布 OPEN_CARD 事件（开卡礼）；同手机号已存在会员幂等返回。 */
    @PostMapping("/open-card")
@RequiresPermission("member:member:write")
    public R<MemberDtos.MemberDetailVO> openCard(@RequestBody MemberDtos.CreateMemberReq req) {
        return R.ok(memberService.openCard(UserContextHolder.require(), req));
    }

    /** 入会入口：发布 JOIN_MEMBER 事件（入会礼）；可带 inviterCode 绑定邀请人并触发 INVITE_REGISTER，已存在会员幂等返回。 */
    @PostMapping("/join")
@RequiresPermission("member:member:write")
    public R<MemberDtos.MemberDetailVO> join(@RequestBody MemberDtos.CreateMemberReq req) {
        return R.ok(memberService.join(UserContextHolder.require(), req));
    }

    @GetMapping("/{id}")
@RequiresPermission("member:member:list")
    public R<MemberDtos.MemberDetailVO> detail(@PathVariable("id") Long id) {
        return R.ok(memberService.detail(UserContextHolder.require(), id));
    }

    @PutMapping("/{id}")
@RequiresPermission("member:member:write")
    public R<MemberDtos.MemberDetailVO> update(@PathVariable("id") Long id,
                                               @RequestBody MemberDtos.UpdateMemberReq req) {
        return R.ok(memberService.update(UserContextHolder.require(), id, req));
    }

    @PostMapping("/{id}/points/adjust")
@RequiresPermission("member:member:write")
    public R<MemberDtos.PointsAdjustVO> adjustPoints(@PathVariable("id") Long id,
                                                     @RequestBody MemberDtos.AdjustPointsReq req) {
        return R.ok(memberService.adjustPoints(UserContextHolder.require(), id, req));
    }

    @GetMapping("/{id}/points-logs")
@RequiresPermission("member:member:list")
    public R<PageResult<MemPointLog>> pointLogs(@PathVariable("id") Long id,
                                                @RequestParam(defaultValue = "1") long pageNum,
                                                @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(memberService.pointLogs(UserContextHolder.require(), id, pageNum, pageSize));
    }

    @GetMapping("/{id}/balance-logs")
@RequiresPermission("member:member:list")
    public R<PageResult<MemBalanceLog>> balanceLogs(@PathVariable("id") Long id,
                                                    @RequestParam(defaultValue = "1") long pageNum,
                                                    @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(memberService.balanceLogs(UserContextHolder.require(), id, pageNum, pageSize));
    }

    @PostMapping("/{id}/tags")
@RequiresPermission("member:member:write")
    public R<List<Long>> bindTags(@PathVariable("id") Long id, @RequestBody TagDtos.BindTagsReq req) {
        return R.ok(tagService.bind(UserContextHolder.require(), id, req));
    }
}
