package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 分布式限流、原子多维滑动窗口配额校验与分布式锁服务（Redis Lua 原子脚本）。
 *
 * <p>核心能力：</p>
 * <ul>
 *   <li>支持基于 Redis ZSET 的多维滑动窗口限流（消除固定窗口边界 2 倍突发），与冷却 {@code SET NX PX} 共同在单条 Lua 脚本中两阶段原子执行：全部维度通过后才统一提交，绝无部分扣减；</li>
 *   <li>支持唯一成员防碰撞（{@code timestamp:nonce:index}），保证同毫秒高并发场景准确计数；</li>
 *   <li>邮件安全路径支持 {@code failClosed=true}，Redis 不可用时抛出 {@link MailSecurityUnavailableException}；</li>
 *   <li>所有错误/告警日志均对 Key 脱敏，绝不记录明文邮箱或敏感标识。</li>
 * </ul>
 */
@Service
public class RateLimitService {

    private static final Logger log = LoggerFactory.getLogger(RateLimitService.class);
    private static final int MAX_LOCAL_ENTRIES = 10_000;
    private static final String REDIS_UNAVAILABLE_MSG = "系统邮件安全校验服务暂不可用，请稍后再试";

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

    /**
     * 两阶段原子多维配额校验与扣减 Lua 脚本（支持 ZSET 滑动窗口 + String 冷却 + 固定窗口）：
     * KEYS[1..n]: 各维度 Key
     * ARGV[1]: nowMs（当前毫秒时间戳）
     * ARGV[2]: nonce（单次请求全局唯一标识，避免同毫秒 ZSET member 碰撞）
     * 随后每 3 个 ARGV 为一组：{maxAllowed, winMs, mode}，mode 取值为 SLIDING_ZSET / COOLDOWN_NX / FIXED_WINDOW。
     */
    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> MULTI_QUOTA_SCRIPT = new DefaultRedisScript<>(
            "local nowMs = tonumber(ARGV[1]) " +
                    "local nonce = ARGV[2] " +
                    "local n = #KEYS " +
                    "for i = 1, n do " +
                    "  local base = 3 + (i - 1) * 3 " +
                    "  local maxAllowed = tonumber(ARGV[base]) " +
                    "  local winMs = tonumber(ARGV[base + 1]) " +
                    "  local mode = ARGV[base + 2] " +
                    "  if mode == 'COOLDOWN_NX' then " +
                    "    local cur = tonumber(redis.call('GET', KEYS[i]) or '0') " +
                    "    if cur >= 1 then " +
                    "      local pttl = redis.call('PTTL', KEYS[i]) " +
                    "      if pttl < 1 then pttl = winMs end " +
                    "      return {0, i, cur, pttl} " +
                    "    end " +
                    "  elseif mode == 'FIXED_WINDOW' then " +
                    "    local cur = tonumber(redis.call('GET', KEYS[i]) or '0') " +
                    "    if cur >= maxAllowed then " +
                    "      local pttl = redis.call('PTTL', KEYS[i]) " +
                    "      if pttl < 1 then pttl = winMs end " +
                    "      return {0, i, cur, pttl} " +
                    "    end " +
                    "  else " +
                    "    local cutoff = nowMs - winMs " +
                    "    redis.call('ZREMRANGEBYSCORE', KEYS[i], '-inf', cutoff) " +
                    "    local cur = redis.call('ZCARD', KEYS[i]) " +
                    "    if cur >= maxAllowed then " +
                    "      local oldest = redis.call('ZRANGE', KEYS[i], 0, 0, 'WITHSCORES') " +
                    "      local retryMs = winMs " +
                    "      if oldest and #oldest >= 2 then " +
                    "        local oldestScore = tonumber(oldest[2]) " +
                    "        if oldestScore then " +
                    "          retryMs = (oldestScore + winMs) - nowMs " +
                    "          if retryMs < 1 then retryMs = 1 end " +
                    "        end " +
                    "      end " +
                    "      return {0, i, cur, retryMs} " +
                    "    end " +
                    "  end " +
                    "end " +
                    "for i = 1, n do " +
                    "  local base = 3 + (i - 1) * 3 " +
                    "  local winMs = tonumber(ARGV[base + 1]) " +
                    "  local mode = ARGV[base + 2] " +
                    "  if mode == 'COOLDOWN_NX' then " +
                    "    redis.call('SET', KEYS[i], '1', 'PX', winMs) " +
                    "  elseif mode == 'FIXED_WINDOW' then " +
                    "    local c = redis.call('INCR', KEYS[i]) " +
                    "    if c == 1 or redis.call('PTTL', KEYS[i]) < 0 then " +
                    "      redis.call('PEXPIRE', KEYS[i], winMs) " +
                    "    end " +
                    "  else " +
                    "    local member = tostring(nowMs) .. ':' .. nonce .. ':' .. tostring(i) " +
                    "    redis.call('ZADD', KEYS[i], nowMs, member) " +
                    "    redis.call('PEXPIRE', KEYS[i], winMs) " +
                    "  end " +
                    "end " +
                    "return {1, 0, 0, 0}",
            List.class
    );

    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then " +
                    "  return redis.call('DEL', KEYS[1]) " +
                    "end " +
                    "return 0",
            Long.class
    );

    private static final DefaultRedisScript<Long> READ_COUNT_SCRIPT = new DefaultRedisScript<>(
            "local t = redis.call('TYPE', KEYS[1]).ok " +
                    "if t == 'zset' then return redis.call('ZCARD', KEYS[1]) end " +
                    "if t == 'string' then return tonumber(redis.call('GET', KEYS[1]) or '0') end " +
                    "return 0",
            Long.class
    );

    private static final DefaultRedisScript<Long> SLIDING_COUNT_SCRIPT = new DefaultRedisScript<>(
            "local t = redis.call('TYPE', KEYS[1]).ok " +
                    "if t == 'zset' then " +
                    "  local cutoff = tonumber(ARGV[1]) - tonumber(ARGV[2]) " +
                    "  redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', cutoff) " +
                    "  return redis.call('ZCARD', KEYS[1]) " +
                    "end " +
                    "if t == 'string' then return tonumber(redis.call('GET', KEYS[1]) or '0') end " +
                    "return 0",
            Long.class
    );

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    private volatile Clock clock = Clock.systemUTC();
    private final AtomicLong memberSeq = new AtomicLong(0);
    private final String instanceTag = UUID.randomUUID().toString().replace("-", "").substring(0, 8);

    private final ConcurrentHashMap<String, LocalWindow> localWindows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> localSlidingWindows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> localValues = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> localExpirations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LocalLockEntry> localLocks = new ConcurrentHashMap<>();
    private final Object localMultiMonitor = new Object();

    public enum QuotaMode {
        SLIDING_ZSET,
        COOLDOWN_NX,
        FIXED_WINDOW
    }

    public record RateLimitDecision(boolean allowed, long currentCount, long retryAfterSeconds) {
    }

    public record QuotaSpec(String key, int maxRequests, Duration window, String label, QuotaMode mode) {
        public QuotaSpec(String key, int maxRequests, Duration window, String label) {
            this(key, maxRequests, window, label, QuotaMode.SLIDING_ZSET);
        }
    }

    public record BatchRateLimitDecision(boolean allowed, String rejectedKey, String rejectedLabel,
                                         long currentCount, long retryAfterSeconds) {
        public static BatchRateLimitDecision ok() {
            return new BatchRateLimitDecision(true, null, null, 0, 0);
        }
    }

    /** 允许测试注入可控时钟，便于精准验证滑动窗口过期与边界突发行径。 */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * 对多个维度配额执行单次原子检查与扣减：任一维度达到上限则整体拒绝，不产生部分扣减。
     */
    public BatchRateLimitDecision tryAcquireAll(List<QuotaSpec> specs, boolean failClosed) {
        if (specs == null || specs.isEmpty()) {
            return BatchRateLimitDecision.ok();
        }
        List<QuotaSpec> active = new ArrayList<>(specs.size());
        for (QuotaSpec spec : specs) {
            if (spec != null && spec.key() != null && spec.maxRequests() > 0 && spec.window() != null) {
                active.add(spec);
            }
        }
        if (active.isEmpty()) {
            return BatchRateLimitDecision.ok();
        }

        long now = clock.millis();

        if (redisTemplate != null) {
            try {
                List<String> keys = new ArrayList<>(active.size());
                String[] args = new String[2 + active.size() * 3];
                args[0] = String.valueOf(now);
                args[1] = instanceTag + "-" + memberSeq.incrementAndGet();
                for (int i = 0; i < active.size(); i++) {
                    QuotaSpec spec = active.get(i);
                    QuotaMode mode = spec.mode() == null ? QuotaMode.SLIDING_ZSET : spec.mode();
                    keys.add(spec.key());
                    int base = 2 + i * 3;
                    args[base] = String.valueOf(spec.maxRequests());
                    args[base + 1] = String.valueOf(Math.max(1000L, spec.window().toMillis()));
                    args[base + 2] = mode.name();
                }
                List<?> result = redisTemplate.execute(MULTI_QUOTA_SCRIPT, keys, (Object[]) args);
                if (result == null || result.isEmpty()) {
                    throw new IllegalStateException("Redis multi-quota script returned empty result");
                }
                long allowedFlag = ((Number) result.get(0)).longValue();
                if (allowedFlag == 1L) {
                    return BatchRateLimitDecision.ok();
                }
                int idx = ((Number) result.get(1)).intValue() - 1;
                QuotaSpec hit = (idx >= 0 && idx < active.size()) ? active.get(idx) : active.get(0);
                long current = ((Number) result.get(2)).longValue();
                long pttlMs = ((Number) result.get(3)).longValue();
                long retrySec = pttlMs > 0 ? (pttlMs + 999) / 1000 : Math.max(1L, hit.window().toSeconds());
                return new BatchRateLimitDecision(false, hit.key(), hit.label(), current, Math.max(1L, retrySec));
            } catch (Exception e) {
                if (failClosed) {
                    log.error("Redis 原子多维限流执行失败，触发 fail-closed 拒绝 dimensions={} reason={}",
                            active.size(), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 原子多维限流不可用，降级本地窗口 reason={}", e.getMessage());
            }
        } else if (failClosed) {
            log.error("StringRedisTemplate 未就绪，触发邮件安全 fail-closed 拒绝");
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }

        synchronized (localMultiMonitor) {
            cleanupLocalIfNeeded(now);
            for (QuotaSpec spec : active) {
                long windowMs = Math.max(1000L, spec.window().toMillis());
                QuotaMode mode = spec.mode() == null ? QuotaMode.SLIDING_ZSET : spec.mode();
                if (mode == QuotaMode.SLIDING_ZSET) {
                    Deque<Long> deque = localSlidingWindows.computeIfAbsent(spec.key(), k -> new ArrayDeque<>());
                    long cutoff = now - windowMs;
                    while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                        deque.pollFirst();
                    }
                    if (deque.size() >= spec.maxRequests()) {
                        long oldest = deque.peekFirst() != null ? deque.peekFirst() : now;
                        long retryMs = Math.max(1L, (oldest + windowMs) - now);
                        return new BatchRateLimitDecision(
                                false, spec.key(), spec.label(), deque.size(), (retryMs + 999) / 1000);
                    }
                } else {
                    LocalWindow bucket = localWindows.computeIfAbsent(spec.key(), k -> new LocalWindow(now + windowMs));
                    if (now >= bucket.expireAt) {
                        bucket.expireAt = now + windowMs;
                        bucket.count = 0;
                    }
                    int limit = mode == QuotaMode.COOLDOWN_NX ? 1 : spec.maxRequests();
                    if (bucket.count >= limit) {
                        long retrySec = Math.max(1L, (bucket.expireAt - now + 999) / 1000);
                        return new BatchRateLimitDecision(false, spec.key(), spec.label(), bucket.count, retrySec);
                    }
                }
            }
            for (QuotaSpec spec : active) {
                long windowMs = Math.max(1000L, spec.window().toMillis());
                QuotaMode mode = spec.mode() == null ? QuotaMode.SLIDING_ZSET : spec.mode();
                if (mode == QuotaMode.SLIDING_ZSET) {
                    Deque<Long> deque = localSlidingWindows.computeIfAbsent(spec.key(), k -> new ArrayDeque<>());
                    deque.addLast(now);
                } else {
                    LocalWindow bucket = localWindows.computeIfAbsent(spec.key(), k -> new LocalWindow(now + windowMs));
                    if (now >= bucket.expireAt) {
                        bucket.expireAt = now + windowMs;
                        bucket.count = 0;
                    }
                    bucket.count++;
                }
            }
            return BatchRateLimitDecision.ok();
        }
    }

    /**
     * 使用 Redis SET NX PX 获取分布式互斥锁（持有唯一 UUID ownerToken）。
     */
    public boolean tryAcquireLock(String lockKey, String ownerToken, Duration ttl, boolean failClosed) {
        if (lockKey == null || lockKey.isBlank() || ownerToken == null || ownerToken.isBlank()) {
            return false;
        }
        long ttlMs = Math.max(1000L, ttl == null ? 25_000L : ttl.toMillis());
        if (redisTemplate != null) {
            try {
                Boolean ok = redisTemplate.opsForValue().setIfAbsent(lockKey, ownerToken, Duration.ofMillis(ttlMs));
                return Boolean.TRUE.equals(ok);
            } catch (Exception e) {
                if (failClosed) {
                    log.error("Redis 分布式锁获取失败，触发 fail-closed 拒绝 key={} reason={}",
                            redactKeyForLog(lockKey), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 分布式锁不可用，降级本地锁 key={} reason={}",
                        redactKeyForLog(lockKey), e.getMessage());
            }
        } else if (failClosed) {
            log.error("StringRedisTemplate 未就绪，分布式锁触发 fail-closed 拒绝 key={}", redactKeyForLog(lockKey));
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }

        long now = clock.millis();
        AtomicBoolean acquired = new AtomicBoolean(false);
        localLocks.compute(lockKey, (k, existing) -> {
            if (existing == null || now >= existing.expireAt) {
                acquired.set(true);
                return new LocalLockEntry(ownerToken, now + ttlMs);
            }
            return existing;
        });
        return acquired.get();
    }

    /**
     * 释放分布式锁：使用 Lua 脚本校验 UUID 持有者匹配后才删除，防止非锁持有者误删。
     */
    public boolean releaseLock(String lockKey, String ownerToken, boolean failClosed) {
        if (lockKey == null || lockKey.isBlank() || ownerToken == null || ownerToken.isBlank()) {
            return false;
        }
        if (redisTemplate != null) {
            try {
                Long deleted = redisTemplate.execute(
                        RELEASE_LOCK_SCRIPT,
                        Collections.singletonList(lockKey),
                        ownerToken
                );
                return deleted != null && deleted > 0L;
            } catch (Exception e) {
                if (failClosed) {
                    log.warn("Redis 分布式锁释放失败 key={} reason={}", redactKeyForLog(lockKey), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 分布式锁释放降级 key={} reason={}", redactKeyForLog(lockKey), e.getMessage());
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }

        AtomicBoolean removed = new AtomicBoolean(false);
        localLocks.computeIfPresent(lockKey, (k, existing) -> {
            if (existing.ownerToken.equals(ownerToken)) {
                removed.set(true);
                return null;
            }
            return existing;
        });
        return removed.get();
    }

    /**
     * 对指定键在时间窗口内进行原子递增并判断是否超过配额（普通接口限流，Redis 异常时降级本地内存）。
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
                log.debug("Redis 限流不可用，降级为本地内存窗口 key={} reason={}",
                        redactKeyForLog(key), e.getMessage());
            }
        }

        long now = clock.millis();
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
        return increment(key, window, false);
    }

    public long increment(String key, Duration window, boolean failClosed) {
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
                if (failClosed) {
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 计数降级 key={}", redactKeyForLog(key));
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        long now = clock.millis();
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

    /** 读取当前窗口计数（同时兼容 ZSET 滑动窗口键与 String 固定窗口键）。 */
    public long getCount(String key) {
        return getCount(key, false);
    }

    public long getCount(String key, boolean failClosed) {
        if (redisTemplate != null) {
            try {
                if (key != null && key.startsWith("rl:mail:sw:")) {
                    Long zCount = redisTemplate.execute(READ_COUNT_SCRIPT, Collections.singletonList(key));
                    return zCount == null ? 0L : zCount;
                }
                String val = redisTemplate.opsForValue().get(key);
                return val == null ? 0 : Long.parseLong(val);
            } catch (Exception e) {
                if (hasWrongTypeError(e)) {
                    try {
                        Long zCount = redisTemplate.execute(READ_COUNT_SCRIPT, Collections.singletonList(key));
                        return zCount == null ? 0L : zCount;
                    } catch (Exception ignored) {
                        if (failClosed) {
                            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                        }
                    }
                }
                if (failClosed) {
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 读取计数降级 key={}", redactKeyForLog(key));
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        long now = clock.millis();
        synchronized (localMultiMonitor) {
            Deque<Long> sw = localSlidingWindows.get(key);
            if (sw != null) {
                return sw.size();
            }
        }
        LocalWindow bucket = localWindows.get(key);
        if (bucket == null) {
            return 0;
        }
        synchronized (bucket) {
            if (now >= bucket.expireAt) {
                return 0;
            }
            return bucket.count;
        }
    }

    /** 按窗口清理过期成员并读取 ZSET 滑动窗口当前有效计数。 */
    public long getSlidingWindowCount(String key, Duration window, boolean failClosed) {
        long windowMs = Math.max(1000L, window == null ? 60_000L : window.toMillis());
        long now = clock.millis();
        if (redisTemplate != null) {
            try {
                Long count = redisTemplate.execute(
                        SLIDING_COUNT_SCRIPT,
                        Collections.singletonList(key),
                        String.valueOf(now),
                        String.valueOf(windowMs)
                );
                return count == null ? 0L : count;
            } catch (Exception e) {
                if (failClosed) {
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 滑动计数降级 key={}", redactKeyForLog(key));
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        synchronized (localMultiMonitor) {
            Deque<Long> deque = localSlidingWindows.get(key);
            if (deque == null) {
                return 0L;
            }
            long cutoff = now - windowMs;
            while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                deque.pollFirst();
            }
            return deque.size();
        }
    }

    /** 保留给非邮件风控调用；邮件路径不再通过退回配额来允许重试。 */
    public void decrement(String key) {
        if (redisTemplate != null) {
            try {
                redisTemplate.execute(DECREMENT_FLOOR_SCRIPT, Collections.singletonList(key));
                return;
            } catch (Exception e) {
                log.debug("Redis 回滚计数降级 key={}", redactKeyForLog(key));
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
        setFlag(key, value, ttl, false);
    }

    public void setFlag(String key, String value, Duration ttl, boolean failClosed) {
        long ttlMs = Math.max(1000L, ttl.toMillis());
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, value, ttl);
                return;
            } catch (Exception e) {
                if (failClosed) {
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis setFlag 降级 key={}", redactKeyForLog(key));
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        long now = clock.millis();
        localValues.put(key, value);
        localExpirations.put(key, now + ttlMs);
    }

    public String getFlag(String key) {
        return getFlag(key, false);
    }

    public String getFlag(String key, boolean failClosed) {
        if (redisTemplate != null) {
            try {
                return redisTemplate.opsForValue().get(key);
            } catch (Exception e) {
                if (failClosed) {
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis getFlag 降级 key={}", redactKeyForLog(key));
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        Long exp = localExpirations.get(key);
        if (exp == null || clock.millis() >= exp) {
            localValues.remove(key);
            localExpirations.remove(key);
            return null;
        }
        return localValues.get(key);
    }

    public long getRemainingTtlSeconds(String key) {
        return getRemainingTtlSeconds(key, false);
    }

    public long getRemainingTtlSeconds(String key, boolean failClosed) {
        if (redisTemplate != null) {
            try {
                Long ttl = redisTemplate.getExpire(key, java.util.concurrent.TimeUnit.SECONDS);
                return ttl == null || ttl < 0 ? 0 : ttl;
            } catch (Exception e) {
                if (failClosed) {
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis getExpire 降级 key={}", redactKeyForLog(key));
            }
        } else if (failClosed) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        long now = clock.millis();
        Long exp = localExpirations.get(key);
        if (exp != null) {
            long rem = exp - now;
            return rem <= 0 ? 0 : (rem + 999) / 1000;
        }
        LocalWindow w = localWindows.get(key);
        if (w != null) {
            long rem = w.expireAt - now;
            return rem <= 0 ? 0 : (rem + 999) / 1000;
        }
        return 0;
    }

    public void delete(String key) {
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(key);
            } catch (Exception e) {
                log.debug("Redis delete 降级 key={}", redactKeyForLog(key));
            }
        }
        localWindows.remove(key);
        synchronized (localMultiMonitor) {
            localSlidingWindows.remove(key);
        }
        localValues.remove(key);
        localExpirations.remove(key);
    }

    /**
     * 对日志中的 Redis Key 脱敏：隐藏任何邮箱片段与长摘要尾部，防止日志暴露 PII 或完整凭证键。
     */
    public static String redactKeyForLog(String key) {
        if (key == null || key.isBlank()) {
            return "unknown";
        }
        int lastColon = key.lastIndexOf(':');
        if (lastColon < 0 || lastColon == key.length() - 1) {
            return key.contains("@") ? AccountIdentifierUtils.maskEmail(key) : key;
        }
        String prefix = key.substring(0, lastColon + 1);
        String tail = key.substring(lastColon + 1);
        if (tail.contains("@")) {
            return prefix + AccountIdentifierUtils.maskEmail(tail);
        }
        if (tail.length() > 12) {
            return prefix + tail.substring(0, 8) + "***";
        }
        return prefix + tail;
    }

    private static boolean hasWrongTypeError(Throwable throwable) {
        Throwable cur = throwable;
        int depth = 0;
        while (cur != null && depth++ < 8) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains("WRONGTYPE")) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private void cleanupLocalIfNeeded(long now) {
        if (localWindows.size() > MAX_LOCAL_ENTRIES) {
            localWindows.entrySet().removeIf(e -> now >= e.getValue().expireAt);
        }
        if (localSlidingWindows.size() > MAX_LOCAL_ENTRIES) {
            localSlidingWindows.entrySet().removeIf(e -> e.getValue().isEmpty());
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
        if (localLocks.size() > MAX_LOCAL_ENTRIES) {
            localLocks.entrySet().removeIf(e -> now >= e.getValue().expireAt);
        }
    }

    private static final class LocalWindow {
        private long expireAt;
        private long count;

        LocalWindow(long expireAt) {
            this.expireAt = expireAt;
        }
    }

    private record LocalLockEntry(String ownerToken, long expireAt) {
    }
}
