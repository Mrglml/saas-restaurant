package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.restaurant.saas.common.context.TraceIdHolder;
import com.restaurant.saas.common.context.UserContext;
import com.restaurant.saas.common.exception.BizException;
import com.restaurant.saas.common.result.ErrorCode;
import com.restaurant.saas.common.result.PageResult;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.entity.MemMemberRule;
import com.restaurant.saas.member.entity.MemMemberRuleAudit;
import com.restaurant.saas.member.mapper.MemMemberRuleAuditMapper;
import com.restaurant.saas.member.mapper.MemMemberRuleMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会员规则写路径与访问控制：
 * - 改默认（TENANT/BRAND）= SET_DEFAULT，只写本层行；
 * - 门店覆盖（STORE）= OVERRIDE，门店只能写/删自己的 STORE 行；
 * - 强制下发 = FORCE_PUSH，删下层覆盖 + 写本层默认 + 审计（docs/05 §2）。
 */
@Service
public class MemberRuleService {

    private final MemMemberRuleMapper ruleMapper;
    private final MemMemberRuleAuditMapper auditMapper;
    private final RuleEffectiveService effectiveService;
    private final OrgLookupService orgLookup;

    public MemberRuleService(MemMemberRuleMapper ruleMapper, MemMemberRuleAuditMapper auditMapper,
                             RuleEffectiveService effectiveService, OrgLookupService orgLookup) {
        this.ruleMapper = ruleMapper;
        this.auditMapper = auditMapper;
        this.effectiveService = effectiveService;
        this.orgLookup = orgLookup;
    }

    // ===================== 读 =====================

    public RuleDtos.EffectiveVO effective(UserContext ctx, Long storeId) {
        Long tenantId = ctx.getTenantId();
        Long brandId = null;
        if (storeId != null) {
            checkStoreAccess(ctx, storeId);
            brandId = orgLookup.brandIdOfStore(tenantId, storeId);
        } else if ("BRAND".equals(ctx.getDataScope())) {
            brandId = ctx.getBrandId();
        }
        return buildEffective(tenantId, brandId, storeId);
    }

    /** 供内部 Feign / 签到 / 晋级等无 UserContext 场景使用。 */
    public Map<String, RuleDtos.RuleItemVO> effectiveForTenant(Long tenantId, Long storeId) {
        Long brandId = storeId == null ? null : orgLookup.brandIdOfStore(tenantId, storeId);
        return effectiveService.get(tenantId, brandId, storeId);
    }

    public RuleDtos.EffectiveVO buildEffective(Long tenantId, Long brandId, Long storeId) {
        Map<String, RuleDtos.RuleItemVO> rules = effectiveService.get(tenantId, brandId, storeId);
        RuleDtos.EffectiveVO vo = new RuleDtos.EffectiveVO();
        vo.setStoreId(storeId);
        vo.setRules(new LinkedHashMap<>(rules));
        return vo;
    }

    public List<RuleDtos.RawRuleVO> rawList(UserContext ctx, String scopeType, Long scopeId) {
        RuleValueValidator.checkScopeType(scopeType);
        Long tenantId = ctx.getTenantId();
        Long targetScopeId = normalizeScopeId(scopeType, scopeId, tenantId);
        checkReadAccess(ctx, scopeType, targetScopeId);
        List<MemMemberRule> rows = ruleMapper.selectList(new LambdaQueryWrapper<MemMemberRule>()
                .eq(MemMemberRule::getTenantId, tenantId)
                .eq(MemMemberRule::getScopeType, scopeType)
                .eq(MemMemberRule::getScopeId, targetScopeId)
                .orderByAsc(MemMemberRule::getRuleKey));
        List<RuleDtos.RawRuleVO> out = new ArrayList<>();
        for (MemMemberRule r : rows) {
            RuleDtos.RawRuleVO vo = new RuleDtos.RawRuleVO();
            vo.setId(r.getId());
            vo.setScopeType(r.getScopeType());
            vo.setScopeId(r.getScopeId());
            vo.setRuleKey(r.getRuleKey());
            vo.setRuleValue(r.getRuleValue());
            vo.setVersion(r.getVersion());
            vo.setUpdatedAt(r.getUpdatedAt());
            out.add(vo);
        }
        return out;
    }

    public PageResult<MemMemberRuleAudit> auditPage(UserContext ctx, long pageNum, long pageSize) {
        long size = Math.min(Math.max(pageSize, 1), 100);
        Long tenantId = ctx.getTenantId();
        String ds = ctx.getDataScope();
        LambdaQueryWrapper<MemMemberRuleAudit> qw = new LambdaQueryWrapper<MemMemberRuleAudit>()
                .eq(MemMemberRuleAudit::getTenantId, tenantId)
                .orderByDesc(MemMemberRuleAudit::getId);
        // 数据范围收敛（DEF-022）：ALL 全量；BRAND 本租户+本品牌+本品牌门店；STORE/CUSTOM 仅本店 STORE 审计
        if ("ALL".equals(ds)) {
            // 连锁管理员：租户全量
        } else if ("BRAND".equals(ds)) {
            Long brandId = ctx.getBrandId();
            List<Long> brandStoreIds = new ArrayList<>();
            if (brandId != null) {
                for (com.restaurant.saas.api.org.OrgStoreDTO s : orgLookup.listStoresSafe(tenantId, null, brandId)) {
                    if (s.getId() != null) brandStoreIds.add(s.getId());
                }
            }
            final Long bid = brandId;
            qw.and(w -> {
                w.nested(x -> x.eq(MemMemberRuleAudit::getScopeType, "TENANT")
                        .eq(MemMemberRuleAudit::getScopeId, tenantId));
                if (bid != null) {
                    w.or(x -> x.eq(MemMemberRuleAudit::getScopeType, "BRAND")
                            .eq(MemMemberRuleAudit::getScopeId, bid));
                }
                if (!brandStoreIds.isEmpty()) {
                    w.or(x -> x.eq(MemMemberRuleAudit::getScopeType, "STORE")
                            .in(MemMemberRuleAudit::getScopeId, brandStoreIds));
                }
            });
        } else if ("STORE".equals(ds) || "CUSTOM".equals(ds)) {
            List<Long> storeIds = ctx.getStoreIds();
            if (storeIds == null || storeIds.isEmpty()) return PageResult.of(0, new ArrayList<>());
            qw.eq(MemMemberRuleAudit::getScopeType, "STORE").in(MemMemberRuleAudit::getScopeId, storeIds);
        } else {
            return PageResult.of(0, new ArrayList<>());
        }
        Page<MemMemberRuleAudit> page = auditMapper.selectPage(new Page<>(Math.max(pageNum, 1), size), qw);
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    // ===================== 写 =====================

    @Transactional
    public RuleDtos.SetResultVO setRules(UserContext ctx, RuleDtos.SetRulesReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        String scopeType = req.getScopeType();
        RuleValueValidator.checkScopeType(scopeType);
        Long tenantId = ctx.getTenantId();
        Long scopeId = normalizeScopeId(scopeType, req.getScopeId(), tenantId);
        if (req.getItems() == null || req.getItems().isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "items 不能为空");
        }
        checkWriteAccess(ctx, scopeType, scopeId);
        String action = "STORE".equals(scopeType) ? "OVERRIDE" : "SET_DEFAULT";

        RuleDtos.SetResultVO result = new RuleDtos.SetResultVO();
        result.setScopeType(scopeType);
        result.setScopeId(scopeId);
        for (RuleDtos.RuleItem item : req.getItems()) {
            RuleValueValidator.validate(item.getRuleKey(), item.getRuleValue());
            String key = item.getRuleKey();
            String value = item.getRuleValue().trim();
            MemMemberRule existing = selectRule(tenantId, scopeType, scopeId, key);
            String oldValue = existing == null ? null : existing.getRuleValue();
            int version = upsert(tenantId, scopeType, scopeId, key, value, ctx.getUserId());
            writeAudit(tenantId, scopeType, scopeId, key, action, oldValue, value, 0, ctx.getUserId());
            RuleDtos.SetResultItem ri = new RuleDtos.SetResultItem();
            ri.setRuleKey(key);
            ri.setRuleValue(value);
            ri.setVersion(version);
            result.getItems().add(ri);
        }
        effectiveService.invalidateTenant(tenantId);
        return result;
    }

    @Transactional
    public boolean deleteRule(UserContext ctx, String scopeType, Long scopeId, String ruleKey) {
        RuleValueValidator.checkScopeType(scopeType);
        if (!RuleValueValidator.isSupportedKey(ruleKey)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "不支持的 ruleKey: " + ruleKey);
        }
        Long tenantId = ctx.getTenantId();
        Long targetScopeId = normalizeScopeId(scopeType, scopeId, tenantId);
        checkWriteAccess(ctx, scopeType, targetScopeId);
        MemMemberRule existing = selectRule(tenantId, scopeType, targetScopeId, ruleKey);
        if (existing == null) return false;
        ruleMapper.deleteById(existing.getId());
        writeAudit(tenantId, scopeType, targetScopeId, ruleKey, "RESET",
                existing.getRuleValue(), null, 0, ctx.getUserId());
        effectiveService.invalidateTenant(tenantId);
        return true;
    }

    @Transactional
    public RuleDtos.ForcePushVO forcePush(UserContext ctx, RuleDtos.SetRulesReq req) {
        if (req == null) throw new BizException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        String scopeType = req.getScopeType();
        RuleValueValidator.checkScopeType(scopeType);
        Long tenantId = ctx.getTenantId();
        Long scopeId = normalizeScopeId(scopeType, req.getScopeId(), tenantId);
        checkWriteAccess(ctx, scopeType, scopeId);
        List<RuleDtos.RuleItem> items = req.getItems() == null ? Collections.emptyList() : req.getItems();
        if (!"STORE".equals(scopeType) && items.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "items 不能为空");
        }
        for (RuleDtos.RuleItem item : items) {
            RuleValueValidator.validate(item.getRuleKey(), item.getRuleValue());
        }
        Long operatorId = ctx.getUserId();

        // STORE 层强制下发 = 清除该门店覆盖（可指定 keys，空表示清全部）
        if ("STORE".equals(scopeType)) {
            int removed = 0;
            LambdaQueryWrapper<MemMemberRule> qw = new LambdaQueryWrapper<MemMemberRule>()
                    .eq(MemMemberRule::getTenantId, tenantId)
                    .eq(MemMemberRule::getScopeType, "STORE")
                    .eq(MemMemberRule::getScopeId, scopeId);
            if (!items.isEmpty()) {
                List<String> keys = new ArrayList<>();
                for (RuleDtos.RuleItem item : items) keys.add(item.getRuleKey());
                qw.in(MemMemberRule::getRuleKey, keys);
            }
            List<MemMemberRule> rows = ruleMapper.selectList(qw);
            for (MemMemberRule row : rows) {
                ruleMapper.deleteById(row.getId());
                writeAudit(tenantId, "STORE", scopeId, row.getRuleKey(), "FORCE_PUSH",
                        row.getRuleValue(), null, 1, operatorId);
                removed++;
            }
            if (rows.isEmpty()) {
                writeAudit(tenantId, "STORE", scopeId, items.isEmpty() ? "*" : items.get(0).getRuleKey(),
                        "FORCE_PUSH", null, null, 0, operatorId);
            }
            effectiveService.invalidateTenant(tenantId);
            return new RuleDtos.ForcePushVO(removed, 0);
        }

        int removedTotal = 0;
        int maxVersion = 0;
        if ("TENANT".equals(scopeType)) {
            for (RuleDtos.RuleItem item : items) {
                String key = item.getRuleKey();
                String value = item.getRuleValue().trim();
                // 冲掉全租户门店层与品牌层覆盖（两层删除条数都计入 removedOverrides 与审计）
                int removedStore = ruleMapper.delete(new LambdaQueryWrapper<MemMemberRule>()
                        .eq(MemMemberRule::getTenantId, tenantId)
                        .eq(MemMemberRule::getScopeType, "STORE")
                        .eq(MemMemberRule::getRuleKey, key));
                int removedBrand = ruleMapper.delete(new LambdaQueryWrapper<MemMemberRule>()
                        .eq(MemMemberRule::getTenantId, tenantId)
                        .eq(MemMemberRule::getScopeType, "BRAND")
                        .eq(MemMemberRule::getRuleKey, key));
                int removed = removedStore + removedBrand;
                MemMemberRule existing = selectRule(tenantId, "TENANT", scopeId, key);
                String oldValue = existing == null ? null : existing.getRuleValue();
                int ver = upsert(tenantId, "TENANT", scopeId, key, value, operatorId);
                writeAudit(tenantId, "TENANT", scopeId, key, "FORCE_PUSH", oldValue, value, removed, operatorId);
                removedTotal += removed;
                maxVersion = Math.max(maxVersion, ver);
            }
        } else { // BRAND
            List<Long> storeIds = orgLookup.requireStoreIdsOfBrand(tenantId, scopeId);
            for (RuleDtos.RuleItem item : items) {
                String key = item.getRuleKey();
                String value = item.getRuleValue().trim();
                int removed = 0;
                if (!storeIds.isEmpty()) {
                    removed = ruleMapper.delete(new LambdaQueryWrapper<MemMemberRule>()
                            .eq(MemMemberRule::getTenantId, tenantId)
                            .eq(MemMemberRule::getScopeType, "STORE")
                            .eq(MemMemberRule::getRuleKey, key)
                            .in(MemMemberRule::getScopeId, storeIds));
                }
                MemMemberRule existing = selectRule(tenantId, "BRAND", scopeId, key);
                String oldValue = existing == null ? null : existing.getRuleValue();
                int ver = upsert(tenantId, "BRAND", scopeId, key, value, operatorId);
                writeAudit(tenantId, "BRAND", scopeId, key, "FORCE_PUSH", oldValue, value, removed, operatorId);
                removedTotal += removed;
                maxVersion = Math.max(maxVersion, ver);
            }
        }
        effectiveService.invalidateTenant(tenantId);
        return new RuleDtos.ForcePushVO(removedTotal, maxVersion);
    }

    // ===================== 访问控制 =====================

    public void checkStoreAccess(UserContext ctx, Long storeId) {
        if ("ALL".equals(ctx.getDataScope())) return;
        if ("BRAND".equals(ctx.getDataScope())) {
            Long brandId = orgLookup.brandIdOfStore(ctx.getTenantId(), storeId);
            if (brandId != null && brandId.equals(ctx.getBrandId())) return;
            throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
        }
        if (ctx.getStoreIds() != null && ctx.getStoreIds().contains(storeId)) return;
        throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
    }

    private void checkReadAccess(UserContext ctx, String scopeType, Long scopeId) {
        if ("STORE".equals(scopeType)) {
            checkStoreAccess(ctx, scopeId);
            return;
        }
        if ("BRAND".equals(scopeType) && !"ALL".equals(ctx.getDataScope())) {
            if (!("BRAND".equals(ctx.getDataScope()) && scopeId.equals(ctx.getBrandId()))) {
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            }
        }
    }

    private void checkWriteAccess(UserContext ctx, String scopeType, Long scopeId) {
        switch (scopeType) {
            case "TENANT":
                if (!"ALL".equals(ctx.getDataScope())) {
                    throw new BizException(ErrorCode.FORBIDDEN, "仅连锁管理员可修改租户默认规则");
                }
                return;
            case "BRAND":
                if ("ALL".equals(ctx.getDataScope())) return;
                if ("BRAND".equals(ctx.getDataScope()) && scopeId.equals(ctx.getBrandId())) return;
                throw new BizException(ErrorCode.FORBIDDEN, "超出数据范围");
            case "STORE":
                checkStoreAccess(ctx, scopeId);
                return;
            default:
                throw new BizException(ErrorCode.BAD_REQUEST, "scopeType 仅支持 TENANT/BRAND/STORE");
        }
    }

    // ===================== 内部工具 =====================

    private Long normalizeScopeId(String scopeType, Long scopeId, Long tenantId) {
        if ("TENANT".equals(scopeType)) return tenantId;
        if (scopeId == null) throw new BizException(ErrorCode.BAD_REQUEST, "scopeId 不能为空");
        return scopeId;
    }

    private MemMemberRule selectRule(Long tenantId, String scopeType, Long scopeId, String ruleKey) {
        List<MemMemberRule> rows = ruleMapper.selectList(new LambdaQueryWrapper<MemMemberRule>()
                .eq(MemMemberRule::getTenantId, tenantId)
                .eq(MemMemberRule::getScopeType, scopeType)
                .eq(MemMemberRule::getScopeId, scopeId)
                .eq(MemMemberRule::getRuleKey, ruleKey));
        return rows.isEmpty() ? null : rows.get(0);
    }

    private int upsert(Long tenantId, String scopeType, Long scopeId, String key, String value, Long operatorId) {
        MemMemberRule existing = selectRule(tenantId, scopeType, scopeId, key);
        LocalDateTime now = LocalDateTime.now();
        if (existing != null) {
            existing.setRuleValue(value);
            existing.setVersion((existing.getVersion() == null ? 0 : existing.getVersion()) + 1);
            existing.setUpdatedBy(operatorId == null ? 0L : operatorId);
            existing.setUpdatedAt(now);
            ruleMapper.updateById(existing);
            return existing.getVersion();
        }
        MemMemberRule row = new MemMemberRule();
        row.setTenantId(tenantId);
        row.setScopeType(scopeType);
        row.setScopeId(scopeId);
        row.setRuleKey(key);
        row.setRuleValue(value);
        row.setVersion(1);
        row.setUpdatedBy(operatorId == null ? 0L : operatorId);
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        ruleMapper.insert(row);
        return 1;
    }

    private void writeAudit(Long tenantId, String scopeType, Long scopeId, String ruleKey, String action,
                            String oldValue, String newValue, int removed, Long operatorId) {
        MemMemberRuleAudit audit = new MemMemberRuleAudit();
        audit.setTenantId(tenantId);
        audit.setScopeType(scopeType);
        audit.setScopeId(scopeId);
        audit.setRuleKey(ruleKey);
        audit.setAction(action);
        audit.setOldValue(oldValue);
        audit.setNewValue(newValue);
        audit.setRemovedStoreOverrides(removed);
        audit.setOperatorId(operatorId == null ? 0L : operatorId);
        audit.setTraceId(TraceIdHolder.get() == null ? "" : TraceIdHolder.get());
        audit.setCreatedAt(LocalDateTime.now());
        auditMapper.insert(audit);
    }
}
