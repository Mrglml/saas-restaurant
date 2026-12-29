package com.restaurant.saas.product.service;

import com.restaurant.saas.product.dto.ProductDtos;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 门店商品缓存两级缓存（本地 Caffeine + Redis）单元测试：JSON 往返、按门店/租户失效、关闭 Redis 走本地、异常降级。 */
class ProductCacheTest {

    @SuppressWarnings("unchecked")
    private static ValueOperations<String, String> opsOf(StringRedisTemplate template) {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        return ops;
    }

    private static ProductCache cacheWith(StringRedisTemplate template, boolean enabled) {
        ProductCache cache = new ProductCache();
        ReflectionTestUtils.setField(cache, "redisTemplate", template);
        ReflectionTestUtils.setField(cache, "redisEnabled", enabled);
        return cache;
    }

    private static ProductDtos.StoreProductVO vo(long productId, String name, String price) {
        ProductDtos.StoreProductVO v = new ProductDtos.StoreProductVO();
        v.setProductId(productId);
        v.setProductName(name);
        v.setSpec("大份");
        v.setUnit("份");
        v.setCategoryId(500L);
        v.setSource("STORE");
        v.setJoinMemberDiscount(true);
        v.setSalePrice(new BigDecimal("30.00"));
        v.setEffectivePrice(new BigDecimal(price));
        v.setPriceSource("STORE");
        v.setStoreStatus(1);
        v.setProductStatus(1);
        v.setStock(20);
        return v;
    }

    @Test
    void putWritesRedisAndNewInstanceReadsFromRedis() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        ProductCache cache = cacheWith(template, true);
        List<ProductDtos.StoreProductVO> list = Arrays.asList(vo(1001L, "招牌牛肉面", "28.50"), vo(1002L, "酸梅汤", "8.00"));
        cache.put(1L, 101L, list);

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(ops).set(eq("saas:cache:prod:v2:plist:1:101"), json.capture(), eq(Duration.ofMinutes(5)));
        assertThat(json.getValue()).contains("招牌牛肉面").contains("28.50");

        // 本地命中：不再访问 Redis
        assertThat(cache.get(1L, 101L)).hasSize(2);
        verify(ops, never()).get(anyString());

        // 新实例（模拟其他节点）：读 Redis 反序列化并回填本地
        StringRedisTemplate template2 = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops2 = opsOf(template2);
        when(ops2.get("saas:cache:prod:v2:plist:1:101")).thenReturn(json.getValue());
        ProductCache cache2 = cacheWith(template2, true);
        List<ProductDtos.StoreProductVO> got = cache2.get(1L, 101L);
        assertThat(got).hasSize(2);
        assertThat(got.get(0).getProductName()).isEqualTo("招牌牛肉面");
        assertThat(got.get(0).getEffectivePrice()).isEqualByComparingTo("28.50");
        assertThat(got.get(0).getStock()).isEqualTo(20);
        assertThat(got.get(0).getJoinMemberDiscount()).isTrue();
        assertThat(cache2.get(1L, 101L)).hasSize(2);
        verify(ops2, times(1)).get("saas:cache:prod:v2:plist:1:101");
    }

    @Test
    void evictStoreAndTenantClearLocalAndRedis() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        opsOf(template);
        when(template.keys("saas:cache:prod:v2:plist:1:*")).thenReturn(new HashSet<>(
                Arrays.asList("saas:cache:prod:v2:plist:1:101", "saas:cache:prod:v2:plist:1:102")));
        ProductCache cache = cacheWith(template, true);
        cache.put(1L, 101L, Collections.singletonList(vo(1001L, "面", "28.50")));
        cache.put(1L, 102L, Collections.singletonList(vo(1002L, "汤", "8.00")));
        cache.put(2L, 201L, Collections.singletonList(vo(1003L, "别家", "9.90")));

        cache.evictStore(1L, 101L);
        verify(template).delete("saas:cache:prod:v2:plist:1:101");
        assertThat(cache.get(1L, 101L)).isNull();
        assertThat(cache.get(1L, 102L)).hasSize(1);

        cache.evictTenant(1L);
        verify(template, times(1)).delete(anyCollection());
        assertThat(cache.get(1L, 102L)).isNull();
        assertThat(cache.get(2L, 201L)).hasSize(1);
    }

    @Test
    void redisDisabledUsesLocalOnly() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ProductCache cache = cacheWith(template, false);
        cache.put(1L, 101L, Collections.singletonList(vo(1001L, "面", "28.50")));
        assertThat(cache.get(1L, 101L)).hasSize(1);
        cache.evictStore(1L, 101L);
        assertThat(cache.get(1L, 101L)).isNull();
        verifyNoInteractions(template);
    }

    @Test
    void redisErrorsDegradeToNullAndAreSwallowed() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.get(anyString())).thenThrow(new RuntimeException("redis down"));
        when(template.keys(anyString())).thenThrow(new RuntimeException("redis down"));
        ProductCache cache = cacheWith(template, true);
        assertThat(cache.get(1L, 101L)).isNull();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> cache.put(1L, 101L, Collections.singletonList(vo(1001L, "面", "28.50"))));
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> cache.evictTenant(1L));
    }
}
