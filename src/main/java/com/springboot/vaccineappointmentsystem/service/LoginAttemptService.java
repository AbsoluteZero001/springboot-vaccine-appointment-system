package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 多维度登录防暴力破解服务（Redis 分布式限流 + 渐进式临时冷却）。
 *
 * <p>采用 IP 维度与 (IP + 账号) 联合维度渐进式冷却，
 * 避免因攻击者高频试探某个账号而永久锁定受害者账号造成拒绝服务；
 * 同时统计账号全局异常失败次数用于触发风险人机验证。</p>
 */
@Service
public class LoginAttemptService {

    private static final Duration FAIL_WINDOW = Duration.ofMinutes(10);
    private static final Duration IP_MINUTE_WINDOW = Duration.ofMinutes(1);
    private static final Duration LEVEL_TTL = Duration.ofMinutes(30);

    @Autowired(required = false)
    private RateLimitService rateLimitService;

    @Autowired(required = false)
    private SecurityProperties securityProperties;

    private volatile RateLimitService fallbackLimiter;

    /** 兼容旧单参调用。 */
    public Map<String, Object> checkBlocked(String account) {
        return checkBlocked(null, account);
    }

    /**
     * 检查当前 IP 或 (IP + 账号) 是否处于冷却期。
     *
     * @return null 表示允许尝试，否则返回限流响应体
     */
    public Map<String, Object> checkBlocked(String clientIp, String rawAccount) {
        RateLimitService limiter = limiter();
        String ip = cleanIp(clientIp);
        String account = normalizeAccountKey(rawAccount);

        if (ip != null) {
            String ipBlockKey = "rl:login:blk:ip:" + ip;
            if (limiter.getFlag(ipBlockKey) != null) {
                long rem = Math.max(1, limiter.getRemainingTtlSeconds(ipBlockKey));
                return freezeResult(rem, getIpFailureMax(), "当前网络登录失败次数过多，已临时冷却 " + rem + " 秒，请稍后再试");
            }
        }

        if (account != null) {
            String pairKey = buildPairKey(ip, account);
            String pairBlockKey = "rl:login:blk:pair:" + pairKey;
            if (limiter.getFlag(pairBlockKey) != null) {
                long rem = Math.max(1, limiter.getRemainingTtlSeconds(pairBlockKey));
                return freezeResult(rem, getAccountIpFailureMax(), "登录失败次数过多，已临时冷却 " + rem + " 秒，请稍后再试");
            }
        }
        return null;
    }

    /** 兼容旧单参调用。 */
    public Map<String, Object> recordFailedAttempt(String account) {
        return recordFailedAttempt(null, account);
    }

    /**
     * 记录登录失败（按 IP 每分钟上限 + (IP + 账号) 渐进式冷却 + 全局账号风险计数）。
     */
    public Map<String, Object> recordFailedAttempt(String clientIp, String rawAccount) {
        RateLimitService limiter = limiter();
        String ip = cleanIp(clientIp);
        String account = normalizeAccountKey(rawAccount);

        int ipMaxPerMin = getIpFailureMax();
        int pairMax = getAccountIpFailureMax();

        // 1. 记录 IP 10 分钟风险计数（用于触发人机验证）
        if (ip != null) {
            limiter.increment("rl:login:fail:ip10m:" + ip, FAIL_WINDOW);
            long ipMinFails = limiter.increment("rl:login:fail:ip1m:" + ip, IP_MINUTE_WINDOW);
            if (ipMinFails >= ipMaxPerMin) {
                long level = limiter.increment("rl:login:lvl:ip:" + ip, LEVEL_TTL);
                long cooldownSec = resolveIpCooldownSeconds(level);
                limiter.setFlag("rl:login:blk:ip:" + ip, "1", Duration.ofSeconds(cooldownSec));
                limiter.delete("rl:login:fail:ip1m:" + ip);
                return freezeResult(cooldownSec, ipMaxPerMin,
                        "当前网络登录失败次数过多，已临时冷却 " + cooldownSec + " 秒，请稍后再试");
            }
        }

        // 2. 记录账号全局风险计数（仅用于触发人机验证风控，绝不永久锁定受害者账号）
        if (account != null) {
            limiter.increment("rl:login:fail:acc:" + account, FAIL_WINDOW);
        }

        // 3. 记录 (IP + 账号) 渐进式冷却
        if (account != null) {
            String pairKey = buildPairKey(ip, account);
            long pairFails = limiter.increment("rl:login:fail:pair:" + pairKey, FAIL_WINDOW);
            if (pairFails >= pairMax) {
                long level = limiter.increment("rl:login:lvl:pair:" + pairKey, LEVEL_TTL);
                long cooldownSec = resolvePairCooldownSeconds(level);
                limiter.setFlag("rl:login:blk:pair:" + pairKey, "1", Duration.ofSeconds(cooldownSec));
                limiter.delete("rl:login:fail:pair:" + pairKey);
                return freezeResult(cooldownSec, pairMax,
                        cooldownSec <= 30
                                ? "登录失败次数过多，已临时冷却30秒，请稍后再试"
                                : "登录失败次数过多，已进入临时安全冷却（" + cooldownSec + "秒）");
            }
            return attemptWarningResult((int) pairFails, pairMax);
        }

        return attemptWarningResult(1, pairMax);
    }

    public void recordSuccess(String account) {
        recordSuccess(null, account);
    }

    public void recordSuccess(String clientIp, String rawAccount) {
        RateLimitService limiter = limiter();
        String ip = cleanIp(clientIp);
        String account = normalizeAccountKey(rawAccount);
        if (account != null) {
            String pairKey = buildPairKey(ip, account);
            limiter.delete("rl:login:fail:pair:" + pairKey);
            limiter.delete("rl:login:blk:pair:" + pairKey);
            limiter.delete("rl:login:lvl:pair:" + pairKey);
            limiter.delete("rl:login:fail:acc:" + account);
        }
        if (ip != null) {
            limiter.delete("rl:login:fail:ip1m:" + ip);
            limiter.delete("rl:login:fail:ip10m:" + ip);
        }
    }

    public boolean isHighRiskAccount(String rawAccount) {
        String account = normalizeAccountKey(rawAccount);
        if (account == null) {
            return false;
        }
        int threshold = securityProperties != null
                ? securityProperties.getRateLimit().getLoginAccountGlobalRiskThreshold()
                : 15;
        return limiter().getCount("rl:login:fail:acc:" + account) >= threshold;
    }

    private long resolveIpCooldownSeconds(long level) {
        long base = securityProperties != null
                ? Math.max(30, securityProperties.getRateLimit().getLoginIpCooldownSeconds())
                : 60;
        if (level <= 1) return base;
        if (level == 2) return base * 2;
        return Math.min(base * 5, 300);
    }

    private long resolvePairCooldownSeconds(long level) {
        if (level <= 1) return 30;
        if (level == 2) return 60;
        return 180;
    }

    private int getIpFailureMax() {
        return securityProperties != null
                ? Math.max(3, securityProperties.getRateLimit().getLoginIpFailuresPerMinute())
                : 10;
    }

    private int getAccountIpFailureMax() {
        return securityProperties != null
                ? Math.max(3, securityProperties.getRateLimit().getLoginAccountIpFailuresMax())
                : 5;
    }

    private Map<String, Object> freezeResult(long seconds, int maxAttempts, String message) {
        Map<String, Object> result = new HashMap<>();
        result.put("attempts", maxAttempts);
        result.put("maxAttempts", maxAttempts);
        result.put("frozen", true);
        result.put("freezeSeconds", seconds);
        result.put("error", message);
        return result;
    }

    private Map<String, Object> attemptWarningResult(int count, int maxAttempts) {
        int remaining = Math.max(0, maxAttempts - count);
        String msg;
        if (count <= 1) {
            msg = "账号或密码错误";
        } else if (remaining == 1) {
            msg = "账号或密码错误（已连续失败" + count + "次，再失败1次将临时冷却）";
        } else {
            msg = "账号或密码错误（已连续失败" + count + "次，还剩" + remaining + "次机会）";
        }
        Map<String, Object> result = new HashMap<>();
        result.put("error", msg);
        result.put("attempts", count);
        result.put("maxAttempts", maxAttempts);
        result.put("frozen", false);
        result.put("freezeSeconds", 0);
        return result;
    }

    private RateLimitService limiter() {
        if (rateLimitService != null) {
            return rateLimitService;
        }
        if (fallbackLimiter == null) {
            synchronized (this) {
                if (fallbackLimiter == null) {
                    fallbackLimiter = new RateLimitService();
                }
            }
        }
        return fallbackLimiter;
    }

    private static String buildPairKey(String ip, String account) {
        return (ip == null ? "local" : ip) + ":" + account;
    }

    private static String cleanIp(String ip) {
        return (ip == null || ip.isBlank()) ? null : ip.trim();
    }

    private static String normalizeAccountKey(String account) {
        return (account == null || account.isBlank()) ? null : account.trim().toLowerCase(Locale.ROOT);
    }
}
