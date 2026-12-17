package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import com.springboot.vaccineappointmentsystem.service.security.MailRedisKeyService;
import com.springboot.vaccineappointmentsystem.service.security.MailSecurityUnavailableException;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.BatchRateLimitDecision;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaMode;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaSpec;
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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 邮箱验证码服务（安全哈希存储 + Redis Lua 原子多维限流 + 分布式发送锁 + 用途隔离）。
 *
 * <p>安全特性：</p>
 * <ul>
 *   <li>使用 {@link SecureRandom} 生成 6 位数字验证码；</li>
 *   <li>仅存储随机盐值与 SHA-256 摘要（不长期保存明文验证码），默认强制使用 Redis 并自动过期（10 分钟）；</li>
 *   <li>60 秒冷却时间跨 REGISTER / LOGIN / PASSWORD_RESET / EMAIL_BIND / PHONE_CHANGE 全局共享；</li>
 *   <li>所有请求尝试额度通过单个 Redis Lua 脚本原子校验与扣减，任一维度超限整体拒绝且无部分扣减；</li>
 *   <li>提供基于 {@code SET NX PX} + UUID Lua 释放的分布式发送锁，覆盖验证码生成与实际 SES 调用过程；</li>
 *   <li>无效邮箱、SES 发送失败或密码重置目标不存在时仅作废未送达验证码，绝不退回请求防刷额度；</li>
 *   <li>开启 {@code failClosedOnRedisError=true} 时，Redis 故障直接拒绝邮件操作（HTTP 503），不降级单机内存。</li>
 * </ul>
 */
@Service
public class EmailVerificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);

    private static final int CODE_LENGTH = 6;
    private static final int SALT_BYTES = 16;
    private static final int MAX_LOCAL_ENTRIES = 5000;
    private static final Duration MINUTE_WINDOW = Duration.ofMinutes(1);
    private static final Duration TEN_MINUTES_WINDOW = Duration.ofMinutes(10);
    private static final Duration HOUR_WINDOW = Duration.ofHours(1);
    private static final Duration DAY_WINDOW = Duration.ofDays(1);
    private static final String REDIS_UNAVAILABLE_MSG = "系统邮件安全校验服务暂不可用，请稍后再试";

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

    @Autowired(required = false)
    private MailRedisKeyService mailRedisKeyService;

    @Autowired(required = false)
    private SecurityProperties securityProperties;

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

    @Value("${app.mail.max-sends-per-ip-per-minute:2}")
    private int maxSendsPerIpPerMinute = 2;

    @Value("${app.mail.max-sends-per-ip-per-10-minutes:5}")
    private int maxSendsPerIpPer10Minutes = 5;

    @Value("${app.mail.max-sends-per-ip-per-hour:10}")
    private int maxSendsPerIpPerHour = 10;

    @Value("${app.mail.max-sends-per-device-per-hour:10}")
    private int maxSendsPerDevicePerHour = 10;

    @Value("${app.mail.global-max-sends-per-minute:30}")
    private int globalMaxSendsPerMinute = 30;

    @Value("${app.mail.global-max-sends-per-hour:100}")
    private int globalMaxSendsPerHour = 100;

    @Value("${app.mail.global-max-sends-per-day:200}")
    private int globalMaxSendsPerDay = 200;

    @Value("${app.mail.send-lock-ttl-seconds:25}")
    private long sendLockTtlSeconds = 25;

    @Value("${app.mail.fail-closed-on-redis-error:true}")
    private boolean failClosedOnRedisError = true;

    private int maxVerifyFailuresPerIpPerHour = 30;

    private volatile RateLimitService fallbackLimiter;
    private volatile MailRedisKeyService fallbackKeyService;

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

    /**
     * 获取邮箱维度分布式发送锁（UUID 标识持有者，覆盖验证码生成与 SES 调用全程）。
     *
     * @return 成功获取时返回 UUID ownerToken；被其他并发请求持有时返回 null
     */
    public String tryAcquireSendLock(String rawEmail) {
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return null;
        }
        String lockKey = buildSendLockKey(email);
        String ownerToken = UUID.randomUUID().toString();
        long ttlSeconds = Math.max(15L, sendLockTtlSeconds);
        boolean acquired = limiter().tryAcquireLock(
                lockKey, ownerToken, Duration.ofSeconds(ttlSeconds), failClosedOnRedisError);
        return acquired ? ownerToken : null;
    }

    /**
     * 使用 Lua 校验 UUID 持有者匹配后再释放分布式发送锁。
     */
    public boolean releaseSendLock(String rawEmail, String ownerToken) {
        String email = normalize(rawEmail);
        if (email.isEmpty() || ownerToken == null || ownerToken.isBlank()) {
            return false;
        }
        try {
            return limiter().releaseLock(buildSendLockKey(email), ownerToken, failClosedOnRedisError);
        } catch (MailSecurityUnavailableException e) {
            log.warn("释放邮箱发送分布式锁时 Redis 异常，将由 TTL 自动过期 email={} reason={}",
                    maskEmail(email), e.getMessage());
            return false;
        }
    }

    /**
     * 当并发发送锁被占用时计算合理的 Retry-After 秒数。
     */
    public long getSendRetryAfterSeconds(String rawEmail) {
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return Math.max(1L, resendIntervalSeconds);
        }
        long cdTtl = limiter().getRemainingTtlSeconds(buildEmailCooldownKey(email), failClosedOnRedisError);
        if (cdTtl > 0) {
            return cdTtl;
        }
        long lockTtl = limiter().getRemainingTtlSeconds(buildSendLockKey(email), failClosedOnRedisError);
        if (lockTtl > 0) {
            return Math.max(lockTtl, Math.max(1L, resendIntervalSeconds));
        }
        return Math.max(1L, resendIntervalSeconds);
    }

    /** 兼容旧调用（默认注册用途）。 */
    public SendCodeResult createCode(String rawEmail, String clientIp) {
        return createCode(VerificationPurpose.REGISTER, rawEmail, clientIp, null);
    }

    /**
     * 原子检查跨用途冷却与全部请求尝试额度，通过后生成并保存验证码哈希摘要。
     */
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

        List<QuotaSpec> requestQuotas = buildRequestQuotaSpecs(email, clientIp, deviceId);
        BatchRateLimitDecision decision = limiter.tryAcquireAll(requestQuotas, failClosedOnRedisError);
        if (!decision.allowed()) {
            return SendCodeResult.fail(formatQuotaMessage(decision), decision.retryAfterSeconds());
        }

        String codeKey = buildCodeKey(effectivePurpose, email);
        String code = generateCode();
        String saltHex = generateSaltHex();
        String hashHex = sha256Hex(saltHex, effectivePurpose, email, code);
        long expireMs = Math.max(0L, codeExpireSeconds) * 1000L;
        HashedCodeEntry entry = new HashedCodeEntry(saltHex, hashHex, now + expireMs, now);
        saveCodeEntry(codeKey, entry);
        clearFailureCount(buildFailKey(effectivePurpose, email));

        return SendCodeResult.ok(code, resendIntervalSeconds, (int) codeExpireSeconds);
    }

    /**
     * 仅作废未送达的验证码与单码失败计数，绝不退回任何请求尝试额度、冷却时间或全局额度。
     */
    public void invalidateCode(VerificationPurpose purpose, String rawEmail) {
        VerificationPurpose effectivePurpose = purpose == null ? VerificationPurpose.REGISTER : purpose;
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return;
        }
        deleteCodeEntry(buildCodeKey(effectivePurpose, email));
        clearFailureCount(buildFailKey(effectivePurpose, email));
    }

    /**
     * 兼容旧方法名：仅作废未送达验证码，不再退回 IP/邮箱/设备/全局配额。
     */
    public void discard(String rawEmail, String clientIp) {
        invalidateCode(VerificationPurpose.REGISTER, rawEmail);
    }

    /**
     * 兼容旧方法名：仅作废未送达验证码，不再退回 IP/邮箱/设备/全局配额。
     */
    public void discard(VerificationPurpose purpose, String rawEmail, String clientIp, String deviceId) {
        invalidateCode(purpose, rawEmail);
    }

    /** 兼容旧调用（默认注册用途）。 */
    public VerifyResult verifyAndConsume(String rawEmail, String rawCode) {
        return verifyAndConsume(VerificationPurpose.REGISTER, rawEmail, rawCode, null);
    }

    /**
     * 预校验验证码有效性但不立即消费（用于注册接口先验码再唯一性检查，防止用户名冲突误消耗合法验证码）。
     */
    public VerifyResult verifyWithoutConsume(VerificationPurpose purpose, String rawEmail, String rawCode, String clientIp) {
        return verifyInternal(purpose, rawEmail, rawCode, clientIp, false);
    }

    /**
     * 校验并消费验证码（用途隔离 + 常时间比对 + 错误次数限制 + 原子性消费）。
     */
    public VerifyResult verifyAndConsume(VerificationPurpose purpose, String rawEmail, String rawCode, String clientIp) {
        return verifyInternal(purpose, rawEmail, rawCode, clientIp, true);
    }

    private VerifyResult verifyInternal(VerificationPurpose purpose, String rawEmail, String rawCode,
                                        String clientIp, boolean consumeOnMatch) {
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
        int verifyIpMaxFailures = securityProperties != null
                ? securityProperties.getRateLimit().getVerifyCodeIpMaxFailuresPerHour()
                : maxVerifyFailuresPerIpPerHour;
        if (cleanIp != null && verifyIpMaxFailures > 0) {
            long ipVerifyFails = limiter().getCount("rl:verify:ip:h:" + cleanIp, failClosedOnRedisError);
            if (ipVerifyFails >= verifyIpMaxFailures) {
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
                limiter().increment("rl:verify:ip:h:" + cleanIp, HOUR_WINDOW, failClosedOnRedisError);
            }
            int attempts = incrementFailureCount(failKey, Math.max(60L, codeExpireSeconds));
            if (attempts >= maxVerifyAttempts) {
                deleteCodeEntry(codeKey);
                clearFailureCount(failKey);
                return VerifyResult.fail("验证码错误次数过多，请重新获取");
            }
            return VerifyResult.fail("验证码不正确，还可尝试 " + (maxVerifyAttempts - attempts) + " 次");
        }

        if (consumeOnMatch) {
            // 原子性删除，防止并发重复消费同一个验证码
            if (!deleteCodeEntry(codeKey)) {
                return VerifyResult.fail("请先获取邮箱验证码");
            }
            clearFailureCount(failKey);
        }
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

    public boolean isFailClosedOnRedisError() {
        return failClosedOnRedisError;
    }

    // ── 内部实现 ────────────────────────────────────────────────

    private List<QuotaSpec> buildRequestQuotaSpecs(String email, String clientIp, String deviceId) {
        MailRedisKeyService keys = keyService();
        String emailHmac = keys.deriveEmailToken(email);
        List<QuotaSpec> specs = new ArrayList<>(10);
        if (resendIntervalSeconds > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:email:cd:" + emailHmac,
                    1,
                    Duration.ofSeconds(resendIntervalSeconds),
                    "email_cooldown",
                    QuotaMode.COOLDOWN_NX));
        }
        if (maxSendsPerHour > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:email:h:" + emailHmac,
                    maxSendsPerHour,
                    HOUR_WINDOW,
                    "email_hour",
                    QuotaMode.SLIDING_ZSET));
        }
        if (maxSendsPerDay > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:email:d:" + emailHmac,
                    maxSendsPerDay,
                    DAY_WINDOW,
                    "email_day",
                    QuotaMode.SLIDING_ZSET));
        }

        String cleanIp = cleanToken(clientIp);
        if (cleanIp != null) {
            if (maxSendsPerIpPerMinute > 0) {
                specs.add(new QuotaSpec(
                        "rl:mail:sw:ip:m:" + cleanIp,
                        maxSendsPerIpPerMinute,
                        MINUTE_WINDOW,
                        "ip_minute",
                        QuotaMode.SLIDING_ZSET));
            }
            if (maxSendsPerIpPer10Minutes > 0) {
                specs.add(new QuotaSpec(
                        "rl:mail:sw:ip:10m:" + cleanIp,
                        maxSendsPerIpPer10Minutes,
                        TEN_MINUTES_WINDOW,
                        "ip_10min",
                        QuotaMode.SLIDING_ZSET));
            }
            if (maxSendsPerIpPerHour > 0) {
                specs.add(new QuotaSpec(
                        "rl:mail:sw:ip:h:" + cleanIp,
                        maxSendsPerIpPerHour,
                        HOUR_WINDOW,
                        "ip_hour",
                        QuotaMode.SLIDING_ZSET));
            }
        }

        String cleanDevice = cleanToken(deviceId);
        if (cleanDevice != null && maxSendsPerDevicePerHour > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:dev:h:" + cleanDevice,
                    maxSendsPerDevicePerHour,
                    HOUR_WINDOW,
                    "device_hour",
                    QuotaMode.SLIDING_ZSET));
        }

        if (globalMaxSendsPerMinute > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:global:m",
                    globalMaxSendsPerMinute,
                    MINUTE_WINDOW,
                    "global_minute",
                    QuotaMode.SLIDING_ZSET));
        }
        if (globalMaxSendsPerHour > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:global:h",
                    globalMaxSendsPerHour,
                    HOUR_WINDOW,
                    "global_hour",
                    QuotaMode.SLIDING_ZSET));
        }
        if (globalMaxSendsPerDay > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:global:d",
                    globalMaxSendsPerDay,
                    DAY_WINDOW,
                    "global_day",
                    QuotaMode.SLIDING_ZSET));
        }
        return specs;
    }

    private String formatQuotaMessage(BatchRateLimitDecision decision) {
        String label = decision.rejectedLabel() == null ? "" : decision.rejectedLabel();
        return switch (label) {
            case "email_cooldown" -> "验证码已发送，请 " + decision.retryAfterSeconds() + " 秒后再试";
            case "email_hour" -> "该邮箱发送次数过多，请 " + Math.max(1L, decision.retryAfterSeconds() / 60) + " 分钟后再试";
            case "email_day" -> "该邮箱今日发送次数已达上限，请明天再试";
            case "device_hour" -> "当前设备发送验证码过于频繁，请稍后再试";
            case "global_minute", "global_hour" -> "系统当前验证码请求较集中，请稍后再试";
            case "global_day" -> "系统今日邮件额度已受保护限流，请稍后再试或联系管理员";
            default -> "当前网络请求过于频繁，请稍后再试";
        };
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

    private MailRedisKeyService keyService() {
        if (mailRedisKeyService != null) {
            return mailRedisKeyService;
        }
        if (fallbackKeyService == null) {
            synchronized (this) {
                if (fallbackKeyService == null) {
                    fallbackKeyService = MailRedisKeyService.standalone(failClosedOnRedisError);
                }
            }
        }
        return fallbackKeyService;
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
                if (failClosedOnRedisError) {
                    log.error("Redis 写入验证码摘要失败，触发 fail-closed 拒绝 key={} reason={}",
                            RateLimitService.redactKeyForLog(key), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 写入验证码摘要降级 key={} reason={}",
                        RateLimitService.redactKeyForLog(key), e.getMessage());
            }
        } else if (failClosedOnRedisError) {
            log.error("StringRedisTemplate 未就绪，拒绝保存验证码摘要 key={}",
                    RateLimitService.redactKeyForLog(key));
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        localCodes.put(key, entry);
    }

    private HashedCodeEntry loadCodeEntry(String key) {
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                return raw == null ? null : HashedCodeEntry.deserialize(raw);
            } catch (Exception e) {
                if (failClosedOnRedisError) {
                    log.error("Redis 读取验证码摘要失败，触发 fail-closed 拒绝 key={} reason={}",
                            RateLimitService.redactKeyForLog(key), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 读取验证码摘要降级 key={} reason={}",
                        RateLimitService.redactKeyForLog(key), e.getMessage());
            }
        } else if (failClosedOnRedisError) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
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
                if (failClosedOnRedisError) {
                    log.error("Redis 删除验证码摘要失败，触发 fail-closed 拒绝 key={} reason={}",
                            RateLimitService.redactKeyForLog(key), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 删除验证码摘要降级 key={} reason={}",
                        RateLimitService.redactKeyForLog(key), e.getMessage());
            }
        } else if (failClosedOnRedisError) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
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
                if (failClosedOnRedisError) {
                    log.error("Redis 递增验证码失败次数失败，触发 fail-closed 拒绝 key={} reason={}",
                            RateLimitService.redactKeyForLog(failKey), e.getMessage());
                    throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG, e);
                }
                log.debug("Redis 递增验证码失败次数降级 key={}", RateLimitService.redactKeyForLog(failKey));
            }
        } else if (failClosedOnRedisError) {
            throw new MailSecurityUnavailableException(REDIS_UNAVAILABLE_MSG);
        }
        return localFailures.merge(failKey, 1, Integer::sum);
    }

    private void clearFailureCount(String failKey) {
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(failKey);
            } catch (Exception e) {
                if (failClosedOnRedisError) {
                    log.warn("Redis 清理验证码失败计数异常 key={} reason={}",
                            RateLimitService.redactKeyForLog(failKey), e.getMessage());
                }
            }
        }
        localFailures.remove(failKey);
    }

    private String buildSendLockKey(String email) {
        return keyService().buildSendLockKey(email);
    }

    private String buildEmailCooldownKey(String email) {
        return keyService().buildEmailCooldownKey(email);
    }

    private String buildCodeKey(VerificationPurpose purpose, String email) {
        return keyService().buildVerificationCodeKey(purpose.name(), email);
    }

    private String buildFailKey(VerificationPurpose purpose, String email) {
        return keyService().buildVerificationFailKey(purpose.name(), email);
    }

    private static String cleanToken(String raw) {
        return (raw == null || raw.isBlank()) ? null : raw.trim();
    }

    private void cleanupLocalIfNeeded(long now) {
        if (localCodes.size() > MAX_LOCAL_ENTRIES) {
            localCodes.entrySet().removeIf(e -> e.getValue().isExpired(now));
        }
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
