package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.member.dto.TagDtos;
import com.restaurant.saas.member.entity.MemMember;
import com.restaurant.saas.member.entity.MemMemberTag;
import com.restaurant.saas.member.entity.MemTag;
import com.restaurant.saas.member.mapper.MemMemberMapper;
import com.restaurant.saas.member.mapper.MemMemberTagMapper;
import com.restaurant.saas.member.mapper.MemTagMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 会员标签：标签 CRUD + 给会员打标。 */
@Service
public class TagService {

    private final MemTagMapper tagMapper;
    private final MemMemberTagMapper memberTagMapper;
    private final MemMemberMapper memberMapper;
    private final SegmentService segmentService;
    private final TagAutoService tagAutoService;
    private final MemberService memberService;

    public TagService(MemTagMapper tagMapper, MemMemberTagMapper memberTagMapper, MemMemberMapper memberMapper,
                      SegmentService segmentService, TagAutoService tagAutoService, MemberService memberService) {
        this.tagMapper = tagMapper;
        this.memberTagMapper = memberTagMapper;
        this.memberMapper = memberMapper;
        this.segmentService = segmentService;
        this.tagAutoService = tagAutoService;
        this.memberService = memberService;
    }

    /** 校验 AUTO 标签规则：非空合法 JSON 且符合分群条件 DSL（field/op/value 或 and/or/not）。 */
    private void validateAutoRule(String ruleJson) {
        if (!StringUtils.hasText(ruleJson)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "AUTO 标签的 ruleJson 不能为空");
        }
        JsonNode node;
        try {
            node = JsonUtil.fromJson(ruleJson, JsonNode.class);
        } catch (Exception e) {
            throw new BizException(ErrorCode.BAD_REQUEST, "AUTO 标签 ruleJson 不是合法 JSON");
        }
        if (node == null || node.isNull() || !node.isObject()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "AUTO 标签规则需为 JSON 对象");
        }
        segmentService.validateRule(node);
    }

    public List<MemTag> list(UserContext ctx) {
        return tagMapper.selectList(new LambdaQueryWrapper<MemTag>()
                .eq(MemTag::getTenantId, ctx.getTenantId())
                .orderByAsc(MemTag::getId));
    }

    public MemTag create(UserContext ctx, TagDtos.TagReq req) {
        requireConfigManage(ctx);
        if (req == null || !StringUtils.hasText(req.getName())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "标签名称不能为空");
        }
        String name = req.getName().trim();
        Long tenantId = ctx.getTenantId();
        Integer count = tagMapper.selectCount(new LambdaQueryWrapper<MemTag>()
                .eq(MemTag::getTenantId, tenantId).eq(MemTag::getName, name));
        if (count != null && count > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST, "标签名称已存在: " + name);
        }
        String ruleType = StringUtils.hasText(req.getRuleType()) ? req.getRuleType() : "MANUAL";
        if (!"MANUAL".equals(ruleType) && !"AUTO".equals(ruleType)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "ruleType 仅支持 MANUAL/AUTO");
        }
        String ruleJson = req.getRuleJson() == null ? "" : req.getRuleJson().trim();
        if ("AUTO".equals(ruleType)) {
            validateAutoRule(ruleJson);
        }
        MemTag tag = new MemTag();
        tag.setTenantId(tenantId);
        tag.setName(name);
        tag.setRuleType(ruleType);
        tag.setRuleJson("AUTO".equals(ruleType) ? ruleJson : "");
        tag.setStatus(req.getStatus() == null ? 1 : req.getStatus());
        tag.setCreatedAt(LocalDateTime.now());
        tagMapper.insert(tag);
        if ("AUTO".equals(ruleType)) {
            // 保存后立即按规则打标（失败仅告警，不阻塞标签创建）
            tagAutoService.applyTagSafely(tag);
        }
        return tag;
    }

    public MemTag update(UserContext ctx, Long id, TagDtos.TagReq req) {
        requireConfigManage(ctx);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        Long tenantId = ctx.getTenantId();
        MemTag tag = tagMapper.selectById(id);
        if (tag == null || !tenantId.equals(tag.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "标签不存在");
        }
        boolean wasAuto = "AUTO".equals(tag.getRuleType());
        if (req.getName() != null) {
            String name = req.getName().trim();
            if (name.isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "标签名称不能为空");
            Integer count = tagMapper.selectCount(new LambdaQueryWrapper<MemTag>()
                    .eq(MemTag::getTenantId, tenantId).eq(MemTag::getName, name).ne(MemTag::getId, id));
            if (count != null && count > 0) throw new BizException(ErrorCode.BAD_REQUEST, "标签名称已存在: " + name);
            tag.setName(name);
        }
        if (req.getRuleType() != null) {
            if (!"MANUAL".equals(req.getRuleType()) && !"AUTO".equals(req.getRuleType())) {
                throw new BizException(ErrorCode.BAD_REQUEST, "ruleType 仅支持 MANUAL/AUTO");
            }
            tag.setRuleType(req.getRuleType());
        }
        if (req.getRuleJson() != null) tag.setRuleJson(req.getRuleJson().trim());
        if (req.getStatus() != null) tag.setStatus(req.getStatus());
        if ("AUTO".equals(tag.getRuleType())) {
            // 仅当调用方显式传入规则或由 MANUAL 改为 AUTO 时校验；存量空规则 AUTO 标签允许改名/停用
            boolean ruleTouched = req.getRuleJson() != null || !wasAuto;
            if (ruleTouched) {
                validateAutoRule(tag.getRuleJson());
            }
        } else {
            tag.setRuleJson("");
        }
        tagMapper.updateById(tag);
        if ("AUTO".equals(tag.getRuleType())) {
            if (StringUtils.hasText(tag.getRuleJson())) {
                tagAutoService.applyTagSafely(tag);
            } else if (tag.getStatus() == null || tag.getStatus() != 1) {
                tagAutoService.clearAutoBindings(tenantId, tag.getId());
            }
        } else {
            // 改为手动标签：清理原自动打标绑定
            tagAutoService.clearAutoBindings(tenantId, tag.getId());
        }
        return tag;
    }

    @Transactional
    public void delete(UserContext ctx, Long id) {
        requireConfigManage(ctx);
        Long tenantId = ctx.getTenantId();
        MemTag tag = tagMapper.selectById(id);
        if (tag == null || !tenantId.equals(tag.getTenantId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "标签不存在");
        }
        memberTagMapper.delete(new LambdaQueryWrapper<MemMemberTag>()
                .eq(MemMemberTag::getTenantId, tenantId).eq(MemMemberTag::getTagId, id));
        tagMapper.deleteById(id);
    }

    /** 给会员绑定标签（重复绑定幂等忽略）。 */
    @Transactional
    public List<Long> bind(UserContext ctx, Long memberId, TagDtos.BindTagsReq req) {
        Long tenantId = ctx.getTenantId();
        MemMember member = memberService.requireAccessible(ctx, memberId);
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        Set<Long> tagIds = new LinkedHashSet<>();
        if (req.getTagIds() != null) tagIds.addAll(req.getTagIds());
        if (req.getTagId() != null) tagIds.add(req.getTagId());
        if (tagIds.isEmpty()) throw new BizException(ErrorCode.BAD_REQUEST, "tagIds 不能为空");
        for (Long tagId : tagIds) {
            MemTag tag = tagMapper.selectById(tagId);
            if (tag == null || !tenantId.equals(tag.getTenantId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "标签不存在: " + tagId);
            }
            Integer count = memberTagMapper.selectCount(new LambdaQueryWrapper<MemMemberTag>()
                    .eq(MemMemberTag::getMemberId, memberId).eq(MemMemberTag::getTagId, tagId));
            if (count != null && count > 0) continue;
            MemMemberTag link = new MemMemberTag();
            link.setTenantId(tenantId);
            link.setMemberId(memberId);
            link.setTagId(tagId);
            link.setSource("MANUAL");
            link.setCreatedAt(LocalDateTime.now());
            memberTagMapper.insert(link);
        }
        return new ArrayList<>(tagIds);
    }

    /** 租户级标签仅连锁/品牌管理员可维护，门店账号只读（DEF-006）。 */
    private void requireConfigManage(UserContext ctx) {
        String ds = ctx == null ? null : ctx.getDataScope();
        if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            throw new BizException(ErrorCode.FORBIDDEN, "门店账号不可维护租户级标签");
        }
    }
}
