package com.restaurant.saas.member.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.entity.MemMemberRule;
import com.restaurant.saas.member.mapper.MemMemberRuleMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 生效会员规则：DEFAULT &lt; TENANT &lt; BRAND &lt; STORE 稀疏覆盖合并。
 * 两级缓存：L1 本地 Caffeine（10 分钟），L2 Redis（saas.redis.enabled=true，key saas:cache:member:rule:{tenantId}:{brandId}:{storeId}）；
 * 写路径按租户失效（本地 + Redis）。
 */
@Service
public class RuleEffectiveService {

    private static final Logger log = LoggerFactory.getLogger(RuleEffectiveService.class);
    private static final String PREFIX = "saas:cache:member:rule:";
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();

    /** 系统默认值。 */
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

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Value("${saas.redis.enabled:false}")
    private boolean redisEnabled;

    public RuleEffectiveService(MemMemberRuleMapper ruleMapper) {
        this.ruleMapper = ruleMapper;
    }

    public Map<String, RuleDtos.RuleItemVO> get(Long tenantId, Long brandId, Long storeId) {
        String key = cacheKey(tenantId, brandId, storeId);
        Map<String, RuleDtos.RuleItemVO> local = cache.getIfPresent(key);
        if (local != null) return local;
        if (redisEnabled && redisTemplate != null) {
            try {
                String json = redisTemplate.opsForValue().get(PREFIX + key);
                if (json != null) {
                    Map<String, RuleDtos.RuleItemVO> cached = MAPPER.readValue(json,
                            new TypeReference<Map<String, RuleDtos.RuleItemVO>>() {});
                    if (cached != null) {
                        cache.put(key, cached);
                        return cached;
                    }
                }
            } catch (Exception e) {
                log.warn("[CACHE] 读取 Redis 会员规则缓存失败 key={} err={}", key, e.getMessage());
            }
        }
        Map<String, RuleDtos.RuleItemVO> computed = compute(tenantId, brandId, storeId);
        cache.put(key, computed);
        if (redisEnabled && redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(PREFIX + key, MAPPER.writeValueAsString(computed), TTL);
            } catch (Exception e) {
                log.warn("[CACHE] 写入 Redis 会员规则缓存失败 key={} err={}", key, e.getMessage());
            }
        }
        return computed;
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
                    match = brandId != null && brandId > 0 && brandId.equals(r.getScopeId());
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

    /** 写路径变更后失效本租户全部合并缓存（本地 + Redis）。 */
    public void invalidateTenant(Long tenantId) {
        if (tenantId == null) return;
        String prefix = tenantId + ":";
        cache.asMap().keySet().removeIf(k -> k.startsWith(prefix));
        if (redisEnabled && redisTemplate != null) {
            try {
                Set<String> keys = redisTemplate.keys(PREFIX + tenantId + ":*");
                if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
            } catch (Exception e) {
                log.warn("[CACHE] 清理 Redis 会员规则缓存失败 tenantId={} err={}", tenantId, e.getMessage());
            }
        }
    }

    private String cacheKey(Long tenantId, Long brandId, Long storeId) {
        return tenantId + ":" + (brandId == null ? 0 : brandId) + ":" + (storeId == null ? 0 : storeId);
    }
}
