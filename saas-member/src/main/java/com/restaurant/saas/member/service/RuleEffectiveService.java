package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.entity.MemMemberRule;
import com.restaurant.saas.member.mapper.MemMemberRuleMapper;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 生效会员规则：DEFAULT &lt; TENANT &lt; BRAND &lt; STORE 稀疏覆盖合并。
 * 本实例用 Caffeine 缓存合并结果（TTL 10min），写路径主动按租户失效；
 * TODO(M2)：接 Redis {t:tid}:mcfg:{storeId} + RocketMQ CFG_CHANGED 广播失效。
 */
@Service
public class RuleEffectiveService {

    /** 系统默认值（docs/03 §3.1）。 */
    public static final Map<String, String> DEFAULTS;

    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(RuleValueValidator.MEMBER_DISCOUNT, "0.95");
        m.put(RuleValueValidator.POINT_EARN_PER_YUAN, "1");
        m.put(RuleValueValidator.POINT_MAX_DEDUCT_RATE, "0.50");
        m.put(RuleValueValidator.POINT_DEDUCT_PER_POINT, "0.01");
        m.put(RuleValueValidator.POINT_EXPIRE_DAYS, "365");
        m.put(RuleValueValidator.GROWTH_PER_YUAN, "1");
        m.put(RuleValueValidator.SIGN_IN_POINTS, "5");
        DEFAULTS = java.util.Collections.unmodifiableMap(m);
    }

    private final MemMemberRuleMapper ruleMapper;
    private final Cache<String, Map<String, RuleDtos.RuleItemVO>> cache = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(10, TimeUnit.MINUTES)
            .build();

    public RuleEffectiveService(MemMemberRuleMapper ruleMapper) {
        this.ruleMapper = ruleMapper;
    }

    public Map<String, RuleDtos.RuleItemVO> get(Long tenantId, Long brandId, Long storeId) {
        String key = cacheKey(tenantId, brandId, storeId);
        return cache.get(key, k -> compute(tenantId, brandId, storeId));
    }

    public Map<String, RuleDtos.RuleItemVO> compute(Long tenantId, Long brandId, Long storeId) {
        Map<String, RuleDtos.RuleItemVO> rules = new LinkedHashMap<>();
        DEFAULTS.forEach((k, v) -> rules.put(k, new RuleDtos.RuleItemVO(v, "DEFAULT", 0)));

        List<MemMemberRule> rows = ruleMapper.selectList(
                new LambdaQueryWrapper<MemMemberRule>().eq(MemMemberRule::getTenantId, tenantId));
        for (String layer : new String[]{"TENANT", "BRAND", "STORE"}) {
            for (MemMemberRule r : rows) {
                if (!layer.equals(r.getScopeType())) continue;
                boolean match;
                if ("BRAND".equals(layer)) {
                    match = brandId != null && brandId.equals(r.getScopeId());
                } else if ("STORE".equals(layer)) {
                    match = storeId != null && storeId.equals(r.getScopeId());
                } else {
                    match = true; // 查询已按 tenant_id 隔离
                }
                if (!match || !rules.containsKey(r.getRuleKey())) continue;
                rules.put(r.getRuleKey(), new RuleDtos.RuleItemVO(r.getRuleValue(), layer, r.getVersion()));
            }
        }
        return rules;
    }

    /** 写路径变更后失效本租户全部合并缓存（保守失效；TODO MQ 精准按 storeId 失效）。 */
    public void invalidateTenant(Long tenantId) {
        if (tenantId == null) return;
        String prefix = tenantId + ":";
        cache.asMap().keySet().removeIf(k -> k.startsWith(prefix));
    }

    private String cacheKey(Long tenantId, Long brandId, Long storeId) {
        return tenantId + ":" + (brandId == null ? 0 : brandId) + ":" + (storeId == null ? 0 : storeId);
    }
}
