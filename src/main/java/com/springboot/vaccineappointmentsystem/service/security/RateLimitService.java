package com.springboot.vaccineappointmentsystem.service.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 分布式限流与冷却计数器（优先使用 Redis 原子脚本，Redis 不可用时平滑降级为进程内窗口）。
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final int MAX_LOCAL_ENTRIES = 10_000;

    private static final DefaultRedisScript<Long> INCREMENT_SCRIPT = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) " +
                    "if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end " +
                    "return c",
            Long.class
    );

    private static final DefaultRedisScript<Long> DECREMENT_FLOOR_SCRIPT = new DefaultRedisScript<>(
            "local c = tonumber(redis.call('GET', KEYS[1]) or '0') " +
                    "if c > 0 then return redis.call('DECR', KEYS[1]) end " +
                    "return 0",
            Long.class
    );

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    private final ConcurrentHashMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> localValues = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> localExpirations = new ConcurrentHashMap<>();

    public record RateLimitDecision(boolean allowed, long currentCount, long retryAfterSeconds) {
    }

    /**
     * 对指定键在时间窗口内进行原子递增并判断是否超过配额。
     */
    public RateLimitDecision tryAcquire(String key, int maxRequests, Duration window) {
        if (maxRequests <= 0) {
            return new RateLimitDecision(true, 0, 0);
        }
        long windowMs = Math.max(1000L, window.toMillis());
        if (redisTemplate != null) {
            try {
                Long count = redisTemplate.execute(
                        INCREMENT_SCRIPT,
                        Collections.singletonList(key),
                        String.valueOf(windowMs)
                );
                if (count != null) {
                    if (count <= maxRequests) {
                        return new RateLimitDecision(true, count, 0);
                    }
                    Long ttlMs = redisTemplate.getExpire(key, java.util.concurrent.TimeUnit.MILLISECONDS);
                    long retrySec = ttlMs != null && ttlMs > 0 ? (ttlMs + 999) / 1000 : window.toSeconds();
                    return new RateLimitDecision(false, count, Math.max(1, retrySec));
                }
            } catch (Exception e) {
                log.debug("Redis 限流不可用，降级为本地内存窗口 key={} reason={}", key, e.getMessage());
            }
        }

        long now = System.currentTimeMillis();
        cleanupLocalIfNeeded(now);
        LocalWindow bucket = localWindows.computeIfAbsent(key, k -> new LocalWindow(now + windowMs));
        synchronized (bucket) {
            if (now >= bucket.expireAt) {
                bucket.expireAt = now + windowMs;
                bucket.count = 0;
            }
            bucket.count++;
            if (bucket.count <= maxRequests) {
                return new RateLimitDecision(true, bucket.count, 0);
            }
            long retrySec = Math.max(1, (bucket.expireAt - now + 999) / 1000);
            return new RateLimitDecision(false, bucket.count, retrySec);
        }
    }

    /** 仅递增计数并返回当前窗口内次数（用于失败尝试统计与风险评估）。 */
    public long increment(String key, Duration window) {
        long windowMs = Math.max(1000L, window.toMillis());
        if (redisTemplate != null) {
            try {
                Long count = redisTemplate.execute(
                        INCREMENT_SCRIPT,
                        Collections.singletonList(key),
                        String.valueOf(windowMs)
                );
                if (count != null) {
                    return count;
                }
            } catch (Exception e) {
                log.debug("Redis 计数降级 key={}", key);
            }
        }
        long now = System.currentTimeMillis();
        cleanupLocalIfNeeded(now);
        LocalWindow bucket = localWindows.computeIfAbsent(key, k -> new LocalWindow(now + windowMs));
        synchronized (bucket) {
            if (now >= bucket.expireAt) {
                bucket.expireAt = now + windowMs;
                bucket.count = 0;
            }
            bucket.count++;
            return bucket.count;
        }
    }

    /** 读取当前窗口计数（不递增）。 */
    public long getCount(String key) {
        if (redisTemplate != null) {
            try {
                String val = redisTemplate.opsForValue().get(key);
                return val == null ? 0 : Long.parseLong(val);
            } catch (Exception e) {
                log.debug("Redis 读取计数降级 key={}", key);
            }
        }
        LocalWindow bucket = localWindows.get(key);
        if (bucket == null) {
            return 0;
        }
        long now = System.currentTimeMillis();
        synchronized (bucket) {
            if (now >= bucket.expireAt) {
                return 0;
            }
            return bucket.count;
        }
    }

    /** 发生上游投递失败时回滚配额（最小为 0）。 */
    public void decrement(String key) {
        if (redisTemplate != null) {
            try {
                redisTemplate.execute(DECREMENT_FLOOR_SCRIPT, Collections.singletonList(key));
                return;
            } catch (Exception e) {
                log.debug("Redis 回滚计数降级 key={}", key);
            }
        }
        LocalWindow bucket = localWindows.get(key);
        if (bucket != null) {
            synchronized (bucket) {
                if (bucket.count > 0) {
                    bucket.count--;
                }
            }
        }
    }

    public void setFlag(String key, String value, Duration ttl) {
        long ttlMs = Math.max(1000L, ttl.toMillis());
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, value, ttl);
                return;
            } catch (Exception e) {
                log.debug("Redis setFlag 降级 key={}", key);
            }
        }
        long now = System.currentTimeMillis();
        localValues.put(key, value);
        localExpirations.put(key, now + ttlMs);
    }

    public String getFlag(String key) {
        if (redisTemplate != null) {
            try {
                return redisTemplate.opsForValue().get(key);
            } catch (Exception e) {
                log.debug("Redis getFlag 降级 key={}", key);
            }
        }
        Long exp = localExpirations.get(key);
        if (exp == null || System.currentTimeMillis() >= exp) {
            localValues.remove(key);
            localExpirations.remove(key);
            return null;
        }
        return localValues.get(key);
    }

    public long getRemainingTtlSeconds(String key) {
        if (redisTemplate != null) {
            try {
                Long ttl = redisTemplate.getExpire(key, java.util.concurrent.TimeUnit.SECONDS);
                return ttl == null || ttl < 0 ? 0 : ttl;
            } catch (Exception e) {
                log.debug("Redis getExpire 降级 key={}", key);
            }
        }
        Long exp = localExpirations.get(key);
        if (exp != null) {
            long rem = exp - System.currentTimeMillis();
            return rem <= 0 ? 0 : (rem + 999) / 1000;
        }
        LocalWindow w = localWindows.get(key);
        if (w != null) {
            long rem = w.expireAt - System.currentTimeMillis();
            return rem <= 0 ? 0 : (rem + 999) / 1000;
        }
        return 0;
    }

    public void delete(String key) {
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(key);
            } catch (Exception e) {
                log.debug("Redis delete 降级 key={}", key);
            }
        }
        localWindows.remove(key);
        localValues.remove(key);
        localExpirations.remove(key);
    }

    private void cleanupLocalIfNeeded(long now) {
        if (localWindows.size() > MAX_LOCAL_ENTRIES) {
            localWindows.entrySet().removeIf(e -> now >= e.getValue().expireAt);
        }
        if (localExpirations.size() > MAX_LOCAL_ENTRIES) {
            localExpirations.entrySet().removeIf(e -> {
                if (now >= e.getValue()) {
                    localValues.remove(e.getKey());
                    return true;
                }
                return false;
            });
        }
    }

    private static final class LocalWindow {
        private long expireAt;
        private long count;

        LocalWindow(long expireAt) {
            this.expireAt = expireAt;
        }
    }
}
