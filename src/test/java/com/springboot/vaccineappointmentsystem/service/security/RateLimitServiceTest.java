package com.springboot.vaccineappointmentsystem.service.security;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link RateLimitService} 单元测试：验证 Redis 正常限流与 Redis 不可用时的平滑降级逻辑。
 */
class RateLimitServiceTest {

    @Test
    void fallsBackToLocalMemoryWindowWhenRedisTemplateIsNull() {
        RateLimitService service = new RateLimitService();
        String key = "rl:unit:null:1";

        RateLimitService.RateLimitDecision d1 = service.tryAcquire(key, 2, Duration.ofSeconds(30));
        RateLimitService.RateLimitDecision d2 = service.tryAcquire(key, 2, Duration.ofSeconds(30));
        RateLimitService.RateLimitDecision d3 = service.tryAcquire(key, 2, Duration.ofSeconds(30));

        assertTrue(d1.allowed());
        assertEquals(1L, d1.currentCount());
        assertTrue(d2.allowed());
        assertEquals(2L, d2.currentCount());
        assertFalse(d3.allowed());
        assertEquals(3L, d3.currentCount());
        assertTrue(d3.retryAfterSeconds() >= 1L);
        assertEquals(3L, service.getCount(key));

        service.decrement(key);
        assertEquals(2L, service.getCount(key));

        service.setFlag("flag:unit:1", "locked", Duration.ofSeconds(20));
        assertEquals("locked", service.getFlag("flag:unit:1"));
        assertTrue(service.getRemainingTtlSeconds("flag:unit:1") > 0L);

        service.delete(key);
        service.delete("flag:unit:1");
        assertEquals(0L, service.getCount(key));
        assertNull(service.getFlag("flag:unit:1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void gracefullyDegradesToLocalMemoryWhenRedisThrowsConnectionFailure() {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> brokenValueOps = mock(ValueOperations.class);
        when(brokenRedis.execute(any(RedisScript.class), anyList(), any()))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));
        when(brokenRedis.execute(any(RedisScript.class), anyList()))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));
        when(brokenRedis.opsForValue()).thenReturn(brokenValueOps);
        when(brokenValueOps.get(anyString()))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));
        doThrow(new RedisConnectionFailureException("Unable to connect to Redis"))
                .when(brokenValueOps).set(anyString(), anyString(), any(Duration.class));
        when(brokenRedis.getExpire(anyString(), any(TimeUnit.class)))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));
        when(brokenRedis.delete(anyString()))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));

        RateLimitService service = new RateLimitService();
        ReflectionTestUtils.setField(service, "redisTemplate", brokenRedis);

        String key = "rl:unit:broken:1";
        assertTrue(service.tryAcquire(key, 2, Duration.ofSeconds(15)).allowed());
        assertTrue(service.tryAcquire(key, 2, Duration.ofSeconds(15)).allowed());
        RateLimitService.RateLimitDecision blocked = service.tryAcquire(key, 2, Duration.ofSeconds(15));
        assertFalse(blocked.allowed());
        assertEquals(3L, blocked.currentCount());
        assertEquals(3L, service.getCount(key));

        service.decrement(key);
        assertEquals(2L, service.getCount(key));
        assertEquals(3L, service.increment(key, Duration.ofSeconds(15)));

        service.setFlag("flag:broken:1", "1", Duration.ofSeconds(10));
        assertEquals("1", service.getFlag("flag:broken:1"));
        assertTrue(service.getRemainingTtlSeconds("flag:broken:1") > 0L);

        service.delete(key);
        service.delete("flag:broken:1");
        assertEquals(0L, service.getCount(key));
        assertNull(service.getFlag("flag:broken:1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void usesRedisLuaScriptAndTtlWhenRedisIsHealthy() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(redis.execute(any(RedisScript.class), eq(List.of("rl:unit:ok")), eq("30000")))
                .thenReturn(1L, 2L, 3L);
        when(redis.getExpire("rl:unit:ok", TimeUnit.MILLISECONDS)).thenReturn(15_000L);
        when(valueOps.get("rl:unit:ok")).thenReturn("3");

        RateLimitService service = new RateLimitService();
        ReflectionTestUtils.setField(service, "redisTemplate", redis);

        assertTrue(service.tryAcquire("rl:unit:ok", 2, Duration.ofSeconds(30)).allowed());
        assertTrue(service.tryAcquire("rl:unit:ok", 2, Duration.ofSeconds(30)).allowed());
        RateLimitService.RateLimitDecision blocked = service.tryAcquire("rl:unit:ok", 2, Duration.ofSeconds(30));

        assertFalse(blocked.allowed());
        assertEquals(3L, blocked.currentCount());
        assertEquals(15L, blocked.retryAfterSeconds());
        assertEquals(3L, service.getCount("rl:unit:ok"));

        service.decrement("rl:unit:ok");
        verify(redis).execute(any(RedisScript.class), eq(List.of("rl:unit:ok")));

        service.delete("rl:unit:ok");
        verify(redis).delete("rl:unit:ok");
    }
}
