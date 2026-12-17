package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.util.JsonUtil;
import com.restaurant.saas.member.dto.TagDtos;
import com.restaurant.saas.member.entity.MemMemberTag;
import com.restaurant.saas.member.entity.MemTag;
import com.restaurant.saas.member.mapper.MemMemberTagMapper;
import com.restaurant.saas.member.mapper.MemTagMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * AUTO 标签自动打标：按标签 ruleJson（与分群同一套条件 DSL）匹配会员，维护 source=AUTO 的绑定。
 * <ul>
 *   <li>命中且未绑定 → 新增 AUTO 绑定；</li>
 *   <li>已绑定但不再命中 → 仅移除 source=AUTO 的绑定，手工 MANUAL 绑定保留；</li>
 *   <li>标签停用 / 改为 MANUAL → 清理该标签全部 AUTO 绑定。</li>
 * </ul>
 * TODO(M3)：多实例部署时定时任务需加分布式锁（Redis/XXL-Job）避免重复执行。
 */
@Service
public class TagAutoService {

    private static final Logger log = LoggerFactory.getLogger(TagAutoService.class);

    private final MemTagMapper tagMapper;
    private final MemMemberTagMapper memberTagMapper;
    private final SegmentService segmentService;
    private final TagAutoService self;

    public TagAutoService(MemTagMapper tagMapper, MemMemberTagMapper memberTagMapper,
                          SegmentService segmentService, @Lazy TagAutoService self) {
        this.tagMapper = tagMapper;
        this.memberTagMapper = memberTagMapper;
        this.segmentService = segmentService;
        this.self = self;
    }

    /** 安全执行单个标签（异常只告警，不阻断标签保存等主流程）。 */
    public TagDtos.TagApplyVO applyTagSafely(MemTag tag) {
        try {
            return self.applyTag(tag);
        } catch (Exception e) {
            log.warn("AUTO 标签自动打标失败 tagId={} err={}", tag == null ? null : tag.getId(), e.getMessage());
            return new TagDtos.TagApplyVO();
        }
    }

    /**
     * 对单个 AUTO 标签执行自动打标（事务内：先移除失效 AUTO 绑定，再补齐新增绑定）。
     * 规则非法/为空时抛 40001，由上层汇总为 failed。
     */
    @Transactional
    public TagDtos.TagApplyVO applyTag(MemTag tag) {
        if (tag == null || tag.getId() == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "标签不存在");
        }
        MemTag latest = tagMapper.selectById(tag.getId());
        if (latest == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "标签不存在");
        }
        Long tenantId = latest.getTenantId();
        TagDtos.TagApplyVO vo = new TagDtos.TagApplyVO();
        vo.setTagId(latest.getId());
        if (!"AUTO".equals(latest.getRuleType()) || latest.getStatus() == null || latest.getStatus() != 1) {
            vo.setRemoved(clearAutoBindings(tenantId, latest.getId()));
            return vo;
        }
        if (!StringUtils.hasText(latest.getRuleJson())) {
            throw new BizException(ErrorCode.BAD_REQUEST, "AUTO 标签规则不能为空");
        }
        JsonNode rule = JsonUtil.fromJson(latest.getRuleJson(), JsonNode.class);
        if (rule == null || rule.isNull() || !rule.isObject()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "AUTO 标签规则需为 JSON 对象");
        }
        Set<Long> matched = new LinkedHashSet<>(segmentService.matchMemberIds(tenantId, rule));
        vo.setMatched(matched.size());

        List<MemMemberTag> links = memberTagMapper.selectList(new LambdaQueryWrapper<MemMemberTag>()
                .eq(MemMemberTag::getTenantId, tenantId)
                .eq(MemMemberTag::getTagId, latest.getId()));
        Set<Long> linkedMemberIds = new HashSet<>();
        List<Long> removeIds = new ArrayList<>();
        for (MemMemberTag link : links) {
            linkedMemberIds.add(link.getMemberId());
            if ("AUTO".equals(link.getSource()) && !matched.contains(link.getMemberId())) {
                removeIds.add(link.getId());
            }
        }
        if (!removeIds.isEmpty()) {
            memberTagMapper.deleteBatchIds(removeIds);
        }
        vo.setRemoved(removeIds.size());

        int added = 0;
        LocalDateTime now = LocalDateTime.now();
        for (Long memberId : matched) {
            if (linkedMemberIds.contains(memberId)) continue;
            MemMemberTag link = new MemMemberTag();
            link.setTenantId(tenantId);
            link.setMemberId(memberId);
            link.setTagId(latest.getId());
            link.setSource("AUTO");
            link.setCreatedAt(now);
            memberTagMapper.insert(link);
            added++;
        }
        vo.setAdded(added);
        return vo;
    }

    /** 清理某标签由自动打标产生的绑定（保留手工绑定），返回清理条数。 */
    public int clearAutoBindings(Long tenantId, Long tagId) {
        int n = memberTagMapper.delete(new LambdaQueryWrapper<MemMemberTag>()
                .eq(MemMemberTag::getTenantId, tenantId)
                .eq(MemMemberTag::getTagId, tagId)
                .eq(MemMemberTag::getSource, "AUTO"));
        return Math.max(n, 0);
    }

    /** 刷新当前租户全部启用的 AUTO 标签（规则为空的存量标签跳过）。 */
    public TagDtos.AutoRefreshVO refreshTenant(Long tenantId) {
        TagDtos.AutoRefreshVO vo = new TagDtos.AutoRefreshVO();
        List<MemTag> tags = tagMapper.selectList(new LambdaQueryWrapper<MemTag>()
                .eq(MemTag::getTenantId, tenantId)
                .eq(MemTag::getRuleType, "AUTO")
                .eq(MemTag::getStatus, 1)
                .orderByAsc(MemTag::getId));
        for (MemTag tag : tags) {
            if (!StringUtils.hasText(tag.getRuleJson())) continue;
            try {
                TagDtos.TagApplyVO r = self.applyTag(tag);
                vo.setTags(vo.getTags() + 1);
                vo.setMatched(vo.getMatched() + r.getMatched());
                vo.setAdded(vo.getAdded() + r.getAdded());
                vo.setRemoved(vo.getRemoved() + r.getRemoved());
            } catch (Exception e) {
                vo.setFailed(vo.getFailed() + 1);
                vo.getFailedTagIds().add(tag.getId());
                log.warn("AUTO 标签自动打标跳过 tagId={} tenantId={} err={}", tag.getId(), tenantId, e.getMessage());
            }
        }
        return vo;
    }

    /** 对所有租户执行自动打标（定时任务入口）。 */
    public TagDtos.AutoRefreshVO applyAllTenants() {
        TagDtos.AutoRefreshVO total = new TagDtos.AutoRefreshVO();
        List<MemTag> tags = tagMapper.selectList(new LambdaQueryWrapper<MemTag>()
                .eq(MemTag::getRuleType, "AUTO")
                .eq(MemTag::getStatus, 1));
        Set<Long> tenantIds = new LinkedHashSet<>();
        for (MemTag tag : tags) {
            if (StringUtils.hasText(tag.getRuleJson()) && tag.getTenantId() != null) {
                tenantIds.add(tag.getTenantId());
            }
        }
        for (Long tenantId : tenantIds) {
            TagDtos.AutoRefreshVO r = refreshTenant(tenantId);
            total.setTags(total.getTags() + r.getTags());
            total.setMatched(total.getMatched() + r.getMatched());
            total.setAdded(total.getAdded() + r.getAdded());
            total.setRemoved(total.getRemoved() + r.getRemoved());
            total.setFailed(total.getFailed() + r.getFailed());
            total.getFailedTagIds().addAll(r.getFailedTagIds());
        }
        return total;
    }
}
