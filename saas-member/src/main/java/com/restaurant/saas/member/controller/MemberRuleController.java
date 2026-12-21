package com.restaurant.saas.member.controller;

import com.restaurant.saas.common.context.UserContextHolder;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.common.result.R;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.entity.MemMemberRuleAudit;
import com.restaurant.saas.member.service.MemberRuleService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import com.restaurant.saas.framework.security.RequiresPermission;

/** 会员规则：生效合并、单层原始行、改默认/覆盖、重置、强制下发、审计。 */
@RestController
@RequestMapping("/api/member/member-rules")
public class MemberRuleController {

    private final MemberRuleService ruleService;

    public MemberRuleController(MemberRuleService ruleService) {
        this.ruleService = ruleService;
    }

    @GetMapping("/effective")
@RequiresPermission("member:rule:list")
    public R<RuleDtos.EffectiveVO> effective(@RequestParam(required = false) Long storeId) {
        return R.ok(ruleService.effective(UserContextHolder.require(), storeId));
    }

    @GetMapping
@RequiresPermission("member:rule:list")
    public R<List<RuleDtos.RawRuleVO>> raw(@RequestParam String scopeType,
                                          @RequestParam(required = false) Long scopeId) {
        return R.ok(ruleService.rawList(UserContextHolder.require(), scopeType, scopeId));
    }

    @PutMapping
@RequiresPermission("member:rule:write")
    public R<RuleDtos.SetResultVO> set(@RequestBody RuleDtos.SetRulesReq req) {
        return R.ok(ruleService.setRules(UserContextHolder.require(), req));
    }

    @DeleteMapping
@RequiresPermission("member:rule:write")
    public R<Boolean> delete(@RequestParam String scopeType,
                             @RequestParam(required = false) Long scopeId,
                             @RequestParam String ruleKey) {
        return R.ok(ruleService.deleteRule(UserContextHolder.require(), scopeType, scopeId, ruleKey));
    }

    @PostMapping("/force-push")
@RequiresPermission("member:rule:push")
    public R<RuleDtos.ForcePushVO> forcePush(@RequestBody RuleDtos.SetRulesReq req) {
        return R.ok(ruleService.forcePush(UserContextHolder.require(), req));
    }

    @GetMapping("/audit")
@RequiresPermission("member:rule:list")
    public R<PageResult<MemMemberRuleAudit>> audit(@RequestParam(defaultValue = "1") long pageNum,
                                                   @RequestParam(defaultValue = "10") long pageSize) {
        return R.ok(ruleService.auditPage(UserContextHolder.require(), pageNum, pageSize));
    }
}
