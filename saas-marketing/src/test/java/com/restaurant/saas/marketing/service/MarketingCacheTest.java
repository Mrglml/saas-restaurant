package com.restaurant.saas.marketing.service;

import com.restaurant.saas.marketing.entity.MktActivity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 营销缓存两级缓存（本地 Caffeine + Redis）单元测试：Redis 读写 JSON、回填本地、按租户失效、关闭 Redis 走本地、异常降级。 */
class MarketingCacheTest {

    @SuppressWarnings("unchecked")
    private static ValueOperations<String, String> opsOf(StringRedisTemplate template) {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        return ops;
    }

    private static MarketingCache cacheWith(StringRedisTemplate template, boolean enabled) {
        MarketingCache cache = new MarketingCache();
        ReflectionTestUtils.setField(cache, "redisTemplate", template);
        ReflectionTestUtils.setField(cache, "redisEnabled", enabled);
        return cache;
    }

    private static MktActivity activity(long id, String name) {
        MktActivity a = new MktActivity();
        a.setId(id);
        a.setTenantId(1L);
        a.setName(name);
        a.setActivityType("ORDER_FULL_REDUCE");
        a.setScopeType("TENANT");
        a.setScopeId(1L);
        a.setStatus("ENABLED");
        a.setPriority(10);
        a.setStartTime(LocalDateTime.of(2026, 12, 21, 0, 0, 0));
        a.setEndTime(LocalDateTime.of(2026, 12, 31, 23, 59, 59));
        return a;
    }

    @Test
    void putWritesRedisAndGetOnNewInstanceRestoresLocalDateTime() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        MarketingCache cache = cacheWith(template, true);
        String key = "1:active:11:101";
        cache.putActivities(key, Collections.singletonList(activity(100L, "满100减20")));

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(ops).set(eq("saas:cache:mkt:" + key), json.capture(), eq(Duration.ofMinutes(5)));
        assertThat(json.getValue()).contains("满100减20").contains("ORDER_FULL_REDUCE");

        // 新实例（模拟另一节点）：本地未命中 → 读 Redis → 反序列化 + 回填本地
        StringRedisTemplate template2 = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops2 = opsOf(template2);
        when(ops2.get("saas:cache:mkt:" + key)).thenReturn(json.getValue());
        MarketingCache cache2 = cacheWith(template2, true);
        List<MktActivity> got = cache2.getActivities(key);
        assertThat(got).hasSize(1);
        assertThat(got.get(0).getName()).isEqualTo("满100减20");
        assertThat(got.get(0).getStartTime()).isEqualTo(LocalDateTime.of(2026, 12, 21, 0, 0, 0));
        assertThat(got.get(0).getEndTime()).isEqualTo(LocalDateTime.of(2026, 12, 31, 23, 59, 59));
        // 第二次读取命中本地缓存，不再访问 Redis
        assertThat(cache2.getActivities(key)).hasSize(1);
        verify(ops2, org.mockito.Mockito.times(1)).get("saas:cache:mkt:" + key);
    }

    @Test
    void evictTenantClearsLocalAndRedisKeys() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        opsOf(template);
        when(template.keys("saas:cache:mkt:1:*")).thenReturn(new HashSet<>(
                Arrays.asList("saas:cache:mkt:1:active:11:101", "saas:cache:mkt:1:active:11:102")));
        MarketingCache cache = cacheWith(template, true);
        cache.putActivities("1:active:11:101", Collections.singletonList(activity(100L, "活动A")));
        cache.putActivities("2:active:21:201", Collections.singletonList(activity(200L, "活动B")));

        cache.evictTenant(1L);

        verify(template).delete(anyCollection());
        // 本地缓存：租户 1 清空、其他租户保留
        assertThat(cache.getActivities("1:active:11:101")).isNull();
        assertThat(cache.getActivities("2:active:21:201")).isNotNull();
    }

    @Test
    void redisDisabledUsesLocalCacheOnly() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        MarketingCache cache = cacheWith(template, false);
        cache.putActivities("1:active:11:101", Collections.singletonList(activity(100L, "本地活动")));
        assertThat(cache.getActivities("1:active:11:101")).hasSize(1);
        cache.evictTenant(1L);
        assertThat(cache.getActivities("1:active:11:101")).isNull();
        verifyNoInteractions(template);
    }

    @Test
    void redisFailuresDegradeGracefully() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.get(anyString())).thenThrow(new RuntimeException("redis down"));
        when(template.keys(anyString())).thenThrow(new RuntimeException("redis down"));
        MarketingCache cache = cacheWith(template, true);

        // 读失败 → 返回 null 由调用方回源；写失败/失效失败不影响主流程
        assertThat(cache.getActivities("1:active:11:101")).isNull();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> cache.putActivities("1:active:11:101", Collections.singletonList(activity(100L, "x"))));
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> cache.evictTenant(1L));
    }

    @Test
    void redisCorruptedJsonFallsBackToNull() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.get(anyString())).thenReturn("{not-json");
        MarketingCache cache = cacheWith(template, true);
        assertThat(cache.getActivities("1:active:11:101")).isNull();
    }
}
