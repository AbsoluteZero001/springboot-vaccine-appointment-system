package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 邮箱验证码服务（安全哈希存储 + Redis 分布式限流 + 用途隔离）。
 *
 * <p>安全特性：</p>
 * <ul>
 *   <li>使用 {@link SecureRandom} 生成 6 位数字验证码；</li>
 *   <li>仅存储随机盐值与 SHA-256 摘要（不长期保存明文验证码），优先使用 Redis 并自动过期（10 分钟）；</li>
 *   <li>严格区分 REGISTER / LOGIN / PASSWORD_RESET / EMAIL_BIND / PHONE_CHANGE 用途，禁止跨用途复用；</li>
 *   <li>验证成功后原子性删除（一次性消费），重发时自动使旧验证码失效并清零错误计数；</li>
 *   <li>多维度限流：同邮箱 60 秒冷却 / 每小时 5 次 / 每日 10 次、同 IP 每小时 10 次、设备维度、全局配额及单码最多错 5 次。</li>
 * </ul>
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);

    private static final int CODE_LENGTH = 6;
    private static final int SALT_BYTES = 16;
    private static final int MAX_LOCAL_ENTRIES = 5000;
    private static final Duration MINUTE_WINDOW = Duration.ofMinutes(1);
    private static final Duration HOUR_WINDOW = Duration.ofHours(1);
    private static final Duration DAY_WINDOW = Duration.ofDays(1);

    public enum VerificationPurpose {
        REGISTER("注册账号", "疫苗预约系统注册验证码"),
        LOGIN("账号登录", "疫苗预约系统登录验证码"),
        PASSWORD_RESET("重置密码", "疫苗预约系统密码重置验证码"),
        EMAIL_BIND("绑定邮箱", "疫苗预约系统邮箱绑定验证码"),
        PHONE_CHANGE("变更手机号", "疫苗预约系统安全验证验证码");

        private final String sceneLabel;
        private final String mailSubject;

        VerificationPurpose(String sceneLabel, String mailSubject) {
            this.sceneLabel = sceneLabel;
            this.mailSubject = mailSubject;
        }

        public String getSceneLabel() {
            return sceneLabel;
        }

        public String getMailSubject() {
            return mailSubject;
        }

        public static VerificationPurpose fromString(String raw) {
            if (raw == null || raw.isBlank()) {
                return REGISTER;
            }
            return VerificationPurpose.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
    }

    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, HashedCodeEntry> localCodes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> localFailures = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Autowired(required = false)
    private RateLimitService rateLimitService;

    @Value("${app.mail.code-expire-seconds:600}")
    private long codeExpireSeconds = 600;

    @Value("${app.mail.resend-interval-seconds:60}")
    private long resendIntervalSeconds = 60;

    @Value("${app.mail.max-verify-attempts:5}")
    private int maxVerifyAttempts = 5;

    @Value("${app.mail.max-sends-per-hour:5}")
    private int maxSendsPerHour = 5;

    @Value("${app.mail.max-sends-per-day:10}")
    private int maxSendsPerDay = 10;

    @Value("${app.mail.max-sends-per-ip-per-minute:10}")
    private int maxSendsPerIpPerMinute = 10;

    @Value("${app.mail.max-sends-per-ip-per-hour:10}")
    private int maxSendsPerIpPerHour = 10;

    @Value("${app.mail.max-sends-per-device-per-hour:10}")
    private int maxSendsPerDevicePerHour = 10;

    @Value("${app.mail.global-max-sends-per-minute:30}")
    private int globalMaxSendsPerMinute = 30;

    @Value("${app.mail.global-max-sends-per-day:200}")
    private int globalMaxSendsPerDay = 200;

    @Value("${security.rate-limit.verify-code.ip-max-failures-per-hour:30}")
    private int maxVerifyFailuresPerIpPerHour = 30;

    private volatile RateLimitService fallbackLimiter;

    // ── 对外 API ────────────────────────────────────────────────

    public record SendCodeResult(boolean success, String message, String code,
                                 long retryAfterSeconds, int expireSeconds) {
        static SendCodeResult ok(String code, long retryAfterSeconds, int expireSeconds) {
            return new SendCodeResult(true, "验证码已发送", code, retryAfterSeconds, expireSeconds);
        }

        static SendCodeResult fail(String message, long retryAfterSeconds) {
            return new SendCodeResult(false, message, null, retryAfterSeconds, 0);
        }
    }

    public record VerifyResult(boolean success, String message) {
        static VerifyResult ok() {
            return new VerifyResult(true, "验证通过");
        }

        static VerifyResult fail(String message) {
            return new VerifyResult(false, message);
        }
    }

    /** 兼容旧调用（默认注册用途）。 */
    public SendCodeResult createCode(String rawEmail, String clientIp) {
        return createCode(VerificationPurpose.REGISTER, rawEmail, clientIp, null);
    }

    public SendCodeResult createCode(VerificationPurpose purpose, String rawEmail, String clientIp, String deviceId) {
        VerificationPurpose effectivePurpose = purpose == null ? VerificationPurpose.REGISTER : purpose;
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return SendCodeResult.fail("邮箱不能为空", 0);
        }
        if (!isValidEmail(email)) {
            return SendCodeResult.fail("邮箱格式不正确，请填写真实可收信的邮箱", 0);
        }

        RateLimitService limiter = limiter();
        long now = System.currentTimeMillis();
        cleanupLocalIfNeeded(now);

        String codeKey = buildCodeKey(effectivePurpose, email);
        HashedCodeEntry existing = loadCodeEntry(codeKey);
        if (existing != null && !existing.isExpired(now) && existing.sentAt > 0 && resendIntervalSeconds > 0) {
            long waitSeconds = ceilSeconds(existing.sentAt + resendIntervalSeconds * 1000L - now);
            if (waitSeconds > 0) {
                return SendCodeResult.fail("验证码已发送，请 " + waitSeconds + " 秒后再试", waitSeconds);
            }
        }

        // 1. 单邮箱每小时上限
        String emailHourKey = "rl:mail:email:h:" + email;
        RateLimitService.RateLimitDecision emailHour = limiter.tryAcquire(emailHourKey, maxSendsPerHour, HOUR_WINDOW);
        if (!emailHour.allowed()) {
            return SendCodeResult.fail("该邮箱发送次数过多，请 " + Math.max(1, emailHour.retryAfterSeconds() / 60) + " 分钟后再试",
                    emailHour.retryAfterSeconds());
        }

        // 2. 单邮箱每日上限
        String emailDayKey = "rl:mail:email:d:" + email;
        RateLimitService.RateLimitDecision emailDay = limiter.tryAcquire(emailDayKey, maxSendsPerDay, DAY_WINDOW);
        if (!emailDay.allowed()) {
            limiter.decrement(emailHourKey);
            return SendCodeResult.fail("该邮箱今日发送次数已达上限，请明天再试", emailDay.retryAfterSeconds());
        }

        // 3. 单 IP 每分钟突发上限与每小时上限
        String cleanIp = cleanToken(clientIp);
        String ipMinKey = cleanIp == null ? null : "rl:mail:ip:m:" + cleanIp;
        String ipHourKey = cleanIp == null ? null : "rl:mail:ip:h:" + cleanIp;
        if (cleanIp != null) {
            RateLimitService.RateLimitDecision ipMin = limiter.tryAcquire(ipMinKey, maxSendsPerIpPerMinute, MINUTE_WINDOW);
            if (!ipMin.allowed()) {
                limiter.decrement(emailHourKey);
                limiter.decrement(emailDayKey);
                return SendCodeResult.fail("当前网络请求过于频繁，请稍后再试", ipMin.retryAfterSeconds());
            }
            RateLimitService.RateLimitDecision ipHour = limiter.tryAcquire(ipHourKey, maxSendsPerIpPerHour, HOUR_WINDOW);
            if (!ipHour.allowed()) {
                limiter.decrement(emailHourKey);
                limiter.decrement(emailDayKey);
                limiter.decrement(ipMinKey);
                return SendCodeResult.fail("当前网络请求过于频繁，请稍后再试", ipHour.retryAfterSeconds());
            }
        }

        // 4. 设备维度限流（可用时）
        String cleanDevice = cleanToken(deviceId);
        String deviceHourKey = cleanDevice == null ? null : "rl:mail:dev:h:" + cleanDevice;
        if (deviceHourKey != null) {
            RateLimitService.RateLimitDecision devHour = limiter.tryAcquire(deviceHourKey, maxSendsPerDevicePerHour, HOUR_WINDOW);
            if (!devHour.allowed()) {
                rollbackQuotas(limiter, emailHourKey, emailDayKey, ipMinKey, ipHourKey, null, null, null);
                return SendCodeResult.fail("当前设备发送验证码过于频繁，请稍后再试", devHour.retryAfterSeconds());
            }
        }

        // 5. 全局邮件发送频率保护（防止批量调用耗尽 SES 额度）
        String globalMinKey = "rl:mail:global:m";
        RateLimitService.RateLimitDecision globalMin = limiter.tryAcquire(globalMinKey, globalMaxSendsPerMinute, MINUTE_WINDOW);
        if (!globalMin.allowed()) {
            rollbackQuotas(limiter, emailHourKey, emailDayKey, ipMinKey, ipHourKey, deviceHourKey, null, null);
            return SendCodeResult.fail("系统当前验证码请求较集中，请稍后再试", globalMin.retryAfterSeconds());
        }
        String globalDayKey = "rl:mail:global:d";
        RateLimitService.RateLimitDecision globalDay = limiter.tryAcquire(globalDayKey, globalMaxSendsPerDay, DAY_WINDOW);
        if (!globalDay.allowed()) {
            rollbackQuotas(limiter, emailHourKey, emailDayKey, ipMinKey, ipHourKey, deviceHourKey, globalMinKey, null);
            return SendCodeResult.fail("系统今日邮件额度已受保护限流，请稍后再试或联系管理员", globalDay.retryAfterSeconds());
        }

        // 6. 生成 6 位随机验证码并使用加盐 SHA-256 哈希存储（不长期存明文）
        String code = generateCode();
        String saltHex = generateSaltHex();
        String hashHex = sha256Hex(saltHex, effectivePurpose, email, code);
        long expireMs = Math.max(0L, codeExpireSeconds) * 1000L;
        HashedCodeEntry entry = new HashedCodeEntry(saltHex, hashHex, now + expireMs, now);
        saveCodeEntry(codeKey, entry);
        clearFailureCount(buildFailKey(effectivePurpose, email));

        return SendCodeResult.ok(code, resendIntervalSeconds, (int) codeExpireSeconds);
    }

    /** 兼容旧调用（默认注册用途）。 */
    public void discard(String rawEmail, String clientIp) {
        discard(VerificationPurpose.REGISTER, rawEmail, clientIp, null);
    }

    /** 发信失败时回滚：删除验证码摘要与失败计数并退回已占用配额。 */
    public void discard(VerificationPurpose purpose, String rawEmail, String clientIp, String deviceId) {
        VerificationPurpose effectivePurpose = purpose == null ? VerificationPurpose.REGISTER : purpose;
        String email = normalize(rawEmail);
        if (!email.isEmpty()) {
            deleteCodeEntry(buildCodeKey(effectivePurpose, email));
            clearFailureCount(buildFailKey(effectivePurpose, email));
        }

        RateLimitService limiter = limiter();
        String cleanIp = cleanToken(clientIp);
        String cleanDevice = cleanToken(deviceId);
        rollbackQuotas(
                limiter,
                email.isEmpty() ? null : "rl:mail:email:h:" + email,
                email.isEmpty() ? null : "rl:mail:email:d:" + email,
                cleanIp == null ? null : "rl:mail:ip:m:" + cleanIp,
                cleanIp == null ? null : "rl:mail:ip:h:" + cleanIp,
                cleanDevice == null ? null : "rl:mail:dev:h:" + cleanDevice,
                "rl:mail:global:m",
                "rl:mail:global:d"
        );
    }

    /** 兼容旧调用（默认注册用途）。 */
    public VerifyResult verifyAndConsume(String rawEmail, String rawCode) {
        return verifyAndConsume(VerificationPurpose.REGISTER, rawEmail, rawCode, null);
    }

    /**
     * 校验并消费验证码（用途隔离 + 常时间比对 + 错误次数限制 + 原子性消费）。
     */
    public VerifyResult verifyAndConsume(VerificationPurpose purpose, String rawEmail, String rawCode, String clientIp) {
        VerificationPurpose effectivePurpose = purpose == null ? VerificationPurpose.REGISTER : purpose;
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return VerifyResult.fail("邮箱不能为空");
        }
        String code = rawCode == null ? "" : rawCode.trim();
        if (code.isEmpty()) {
            return VerifyResult.fail("请输入邮箱验证码");
        }

        String cleanIp = cleanToken(clientIp);
        if (cleanIp != null && maxVerifyFailuresPerIpPerHour > 0) {
            long ipVerifyFails = limiter().getCount("rl:verify:ip:h:" + cleanIp);
            if (ipVerifyFails >= maxVerifyFailuresPerIpPerHour) {
                return VerifyResult.fail("验证码校验错误次数过多，请稍后再试");
            }
        }

        String codeKey = buildCodeKey(effectivePurpose, email);
        String failKey = buildFailKey(effectivePurpose, email);
        HashedCodeEntry entry = loadCodeEntry(codeKey);
        if (entry == null) {
            return VerifyResult.fail("请先获取邮箱验证码");
        }

        long now = System.currentTimeMillis();
        if (entry.isExpired(now)) {
            deleteCodeEntry(codeKey);
            clearFailureCount(failKey);
            return VerifyResult.fail("验证码已过期，请重新获取");
        }

        String expectedHashHex = sha256Hex(entry.saltHex, effectivePurpose, email, code);
        boolean matched = MessageDigest.isEqual(
                expectedHashHex.getBytes(StandardCharsets.US_ASCII),
                entry.hashHex.getBytes(StandardCharsets.US_ASCII)
        );
        if (!matched) {
            if (cleanIp != null) {
                limiter().increment("rl:verify:ip:h:" + cleanIp, HOUR_WINDOW);
            }
            int attempts = incrementFailureCount(failKey, Math.max(60L, codeExpireSeconds));
            if (attempts >= maxVerifyAttempts) {
                deleteCodeEntry(codeKey);
                clearFailureCount(failKey);
                return VerifyResult.fail("验证码错误次数过多，请重新获取");
            }
            return VerifyResult.fail("验证码不正确，还可尝试 " + (maxVerifyAttempts - attempts) + " 次");
        }

        // 原子性删除，防止并发重复消费同一个验证码
        if (!deleteCodeEntry(codeKey)) {
            return VerifyResult.fail("请先获取邮箱验证码");
        }
        clearFailureCount(failKey);
        return VerifyResult.ok();
    }

    /** 邮箱脱敏展示：tangjinjie@ganlion.cc → t***e@ganlion.cc */
    public static String maskEmail(String rawEmail) {
        return AccountIdentifierUtils.maskEmail(rawEmail);
    }

    public static String normalize(String email) {
        return AccountIdentifierUtils.normalizeEmail(email);
    }

    public static boolean isValidEmail(String email) {
        return AccountIdentifierUtils.isValidEmail(email);
    }

    // ── 内部实现 ────────────────────────────────────────────────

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

    private void rollbackQuotas(RateLimitService limiter, String... keys) {
        for (String key : keys) {
            if (key != null) {
                limiter.decrement(key);
            }
        }
    }

    private String generateCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    private String generateSaltHex() {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return HexFormat.of().formatHex(salt);
    }

    private String sha256Hex(String saltHex, VerificationPurpose purpose, String email, String code) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = saltHex + ":" + purpose.name() + ":" + email + ":" + code;
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private void saveCodeEntry(String key, HashedCodeEntry entry) {
        if (redisTemplate != null) {
            try {
                Duration ttl = Duration.ofSeconds(Math.max(1L, codeExpireSeconds));
                redisTemplate.opsForValue().set(key, entry.serialize(), ttl);
                return;
            } catch (Exception e) {
                log.debug("Redis 写入验证码摘要降级 key={} reason={}", key, e.getMessage());
            }
        }
        localCodes.put(key, entry);
    }

    private HashedCodeEntry loadCodeEntry(String key) {
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                return raw == null ? null : HashedCodeEntry.deserialize(raw);
            } catch (Exception e) {
                log.debug("Redis 读取验证码摘要降级 key={} reason={}", key, e.getMessage());
            }
        }
        return localCodes.get(key);
    }

    private boolean deleteCodeEntry(String key) {
        if (redisTemplate != null) {
            try {
                Boolean deleted = redisTemplate.delete(key);
                localCodes.remove(key);
                return Boolean.TRUE.equals(deleted);
            } catch (Exception e) {
                log.debug("Redis 删除验证码摘要降级 key={} reason={}", key, e.getMessage());
            }
        }
        return localCodes.remove(key) != null;
    }

    private int incrementFailureCount(String failKey, long ttlSeconds) {
        if (redisTemplate != null) {
            try {
                Long val = redisTemplate.opsForValue().increment(failKey);
                if (val != null && val == 1) {
                    redisTemplate.expire(failKey, Duration.ofSeconds(ttlSeconds));
                }
                if (val != null) {
                    return val.intValue();
                }
            } catch (Exception e) {
                log.debug("Redis 递增验证码失败次数降级 key={}", failKey);
            }
        }
        return localFailures.merge(failKey, 1, Integer::sum);
    }

    private void clearFailureCount(String failKey) {
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(failKey);
            } catch (Exception ignored) {
            }
        }
        localFailures.remove(failKey);
    }

    private static String buildCodeKey(VerificationPurpose purpose, String email) {
        return "auth:email_code:" + purpose.name() + ":" + email;
    }

    private static String buildFailKey(VerificationPurpose purpose, String email) {
        return "auth:email_code_fail:" + purpose.name() + ":" + email;
    }

    private static String cleanToken(String raw) {
        return (raw == null || raw.isBlank()) ? null : raw.trim();
    }

    private long ceilSeconds(long ms) {
        return ms <= 0 ? 0 : (ms + 999) / 1000;
    }

    private void cleanupLocalIfNeeded(long now) {
        if (localCodes.size() < MAX_LOCAL_ENTRIES) {
            return;
        }
        localCodes.entrySet().removeIf(e -> e.getValue().isExpired(now));
        if (localFailures.size() > MAX_LOCAL_ENTRIES) {
            localFailures.clear();
        }
    }

    private record HashedCodeEntry(String saltHex, String hashHex, long expireAt, long sentAt) {
        boolean isExpired(long now) {
            return now >= expireAt;
        }

        String serialize() {
            return saltHex + "|" + hashHex + "|" + expireAt + "|" + sentAt;
        }

        static HashedCodeEntry deserialize(String raw) {
            String[] parts = raw.split("\\|");
            if (parts.length != 4) {
                return null;
            }
            try {
                return new HashedCodeEntry(
                        parts[0],
                        parts[1],
                        Long.parseLong(parts[2]),
                        Long.parseLong(parts[3])
                );
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }
}
