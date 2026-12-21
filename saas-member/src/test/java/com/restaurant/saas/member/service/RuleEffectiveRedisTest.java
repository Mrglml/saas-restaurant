package com.restaurant.saas.member.service;

import com.restaurant.saas.member.dto.RuleDtos;
import com.restaurant.saas.member.mapper.MemMemberRuleMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 会员规则生效缓存 Redis 两级缓存单元测试：未命中计算并写 Redis、命中 Redis 反序列化回填本地、按租户清 Redis、关闭走本地。 */
class RuleEffectiveRedisTest {

    @SuppressWarnings("unchecked")
    private static ValueOperations<String, String> opsOf(StringRedisTemplate template) {
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        return ops;
    }

    private static RuleEffectiveService service(MemMemberRuleMapper mapper, StringRedisTemplate template, boolean enabled) {
        RuleEffectiveService svc = new RuleEffectiveService(mapper);
        ReflectionTestUtils.setField(svc, "redisTemplate", template);
        ReflectionTestUtils.setField(svc, "redisEnabled", enabled);
        return svc;
    }

    @Test
    void missComputesThenWritesRedisAndHitOnNewInstanceReadsRedis() {
        MemMemberRuleMapper mapper = mock(MemMemberRuleMapper.class);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.get(anyString())).thenReturn(null);

        RuleEffectiveService svc = service(mapper, template, true);
        Map<String, RuleDtos.RuleItemVO> rules = svc.get(1L, 0L, 101L);
        assertThat(rules.get("MEMBER.DISCOUNT").getValue()).isEqualTo("0.95");
        assertThat(rules.get("POINT.EARN_PER_YUAN").getValue()).isEqualTo("1");

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(ops).set(eq("saas:cache:member:rule:1:0:101"), json.capture(), eq(Duration.ofMinutes(10)));
        assertThat(json.getValue()).contains("MEMBER.DISCOUNT").contains("DEFAULT");
        verify(mapper, times(1)).selectList(any());

        // 另一实例：本地无缓存、Redis 命中 → 不再查库
        MemMemberRuleMapper mapper2 = mock(MemMemberRuleMapper.class);
        StringRedisTemplate template2 = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops2 = opsOf(template2);
        when(ops2.get("saas:cache:member:rule:1:0:101")).thenReturn(json.getValue());
        RuleEffectiveService svc2 = service(mapper2, template2, true);
        Map<String, RuleDtos.RuleItemVO> fromRedis = svc2.get(1L, 0L, 101L);
        assertThat(fromRedis.get("MEMBER.DISCOUNT").getValue()).isEqualTo("0.95");
        assertThat(fromRedis.get("POINT.EARN_PER_YUAN").getSource()).isEqualTo("DEFAULT");
        verify(mapper2, never()).selectList(any());
    }

    @Test
    void invalidateTenantClearsLocalAndRedisKeys() {
        MemMemberRuleMapper mapper = mock(MemMemberRuleMapper.class);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        opsOf(template);
        when(template.keys("saas:cache:member:rule:1:*")).thenReturn(
                new HashSet<>(Collections.singletonList("saas:cache:member:rule:1:0:101")));

        RuleEffectiveService svc = service(mapper, template, true);
        svc.get(1L, 0L, 101L);
        svc.get(2L, 0L, 201L);
        svc.invalidateTenant(1L);

        verify(template).delete(anyCollection());
        // 租户 1 缓存已清 → 再次 get 会重新查库；租户 2 仍命中本地
        svc.get(1L, 0L, 101L);
        verify(mapper, times(3)).selectList(any());
        svc.get(2L, 0L, 201L);
        verify(mapper, times(3)).selectList(any());
    }

    @Test
    void redisDisabledUsesLocalOnly() {
        MemMemberRuleMapper mapper = mock(MemMemberRuleMapper.class);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        RuleEffectiveService svc = service(mapper, template, false);
        assertThat(svc.get(1L, 0L, 101L)).containsKey("MEMBER.DISCOUNT");
        assertThat(svc.get(1L, 0L, 101L)).containsKey("MEMBER.DISCOUNT");
        verify(mapper, times(1)).selectList(any());
        svc.invalidateTenant(1L);
        svc.get(1L, 0L, 101L);
        verify(mapper, times(2)).selectList(any());
        verifyNoInteractions(template);
    }

    @Test
    void redisErrorFallsBackToDatabase() {
        MemMemberRuleMapper mapper = mock(MemMemberRuleMapper.class);
        when(mapper.selectList(any())).thenReturn(Collections.emptyList());
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = opsOf(template);
        when(ops.get(anyString())).thenThrow(new RuntimeException("redis down"));

        RuleEffectiveService svc = service(mapper, template, true);
        Map<String, RuleDtos.RuleItemVO> rules = svc.get(1L, 0L, 101L);
        assertThat(rules.get("MEMBER.DISCOUNT").getValue()).isEqualTo("0.95");
        // 写 Redis 打桩未设置会返回 null（不抛异常），验证无异常即可
    }
}
