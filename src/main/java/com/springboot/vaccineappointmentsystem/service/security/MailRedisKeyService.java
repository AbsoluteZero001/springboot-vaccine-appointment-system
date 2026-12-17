package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 邮箱 Redis Key 隐私派生服务（规范化 + HMAC-SHA256）。
 *
 * <p>设计原则：</p>
 * <ul>
 *   <li>先通过 {@link AccountIdentifierUtils#normalizeEmail(String)} 规范化邮箱，再使用独立密钥执行 HMAC-SHA256；</li>
 *   <li>所有邮箱维度的发送锁、冷却、滑动计数、验证码摘要与失败计数均使用派生摘要，Redis Key 绝不暴露明文邮箱 PII；</li>
 *   <li>严禁与 {@code JWT_SECRET} 共用密钥；</li>
 *   <li>生产环境（{@code prod}）缺失、过弱或与 {@code JWT_SECRET} 相同将在启动阶段直接拒绝启动，绝不自动生成临时随机密钥；</li>
 *   <li>非 {@code prod} 运行时若缺失且开启 {@code failClosedOnRedisError}，同样在发码/校验路径拒绝请求（HTTP 503）。</li>
 * </ul>
 */
@Service
public class MailRedisKeyService {

    private static final Logger log = LoggerFactory.getLogger(MailRedisKeyService.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String DOMAIN_SEPARATOR = "mail-redis-key:v1:";
    private static final int MIN_SECRET_LENGTH = 32;
    private static final String POJO_NON_PROD_UNIT_SECRET =
            "unit-pojo-only-mail-redis-hmac-key-do-not-use-in-spring-or-prod-012345";

    @Value("${app.mail.redis-key-hmac-secret:}")
    private String hmacSecret = "";

    @Value("${jwt.secret:}")
    private String jwtSecret = "";

    @Value("${app.mail.fail-closed-on-redis-error:true}")
    private boolean failClosedOnRedisError = true;

    @Autowired(required = false)
    private Environment environment;

    @Autowired
    public MailRedisKeyService() {
    }

    public MailRedisKeyService(String hmacSecret) {
        this(hmacSecret, true);
    }

    public MailRedisKeyService(String hmacSecret, boolean failClosedOnRedisError) {
        this.hmacSecret = hmacSecret == null ? "" : hmacSecret;
        this.failClosedOnRedisError = failClosedOnRedisError;
    }

    public static MailRedisKeyService standalone(boolean failClosedOnRedisError) {
        return new MailRedisKeyService("", failClosedOnRedisError);
    }

    @PostConstruct
    public void validateOnStartup() {
        if (isProdProfile()) {
            String problem = findConfigProblem(hmacSecret, jwtSecret, true);
            if (problem != null) {
                log.error("邮件安全启动校验失败: {}", problem);
                throw new IllegalStateException(problem);
            }
        } else {
            String trimmed = hmacSecret == null ? "" : hmacSecret.trim();
            String jwtTrimmed = jwtSecret == null ? "" : jwtSecret.trim();
            if (!trimmed.isEmpty() && !jwtTrimmed.isEmpty() && trimmed.equals(jwtTrimmed)) {
                log.error("安全配置错误：MAIL_REDIS_KEY_HMAC_SECRET 不得与 JWT_SECRET 共用");
                throw new IllegalStateException("MAIL_REDIS_KEY_HMAC_SECRET 不得与 JWT_SECRET 共用");
            }
        }
    }

    /**
     * 将输入邮箱规范化后派生为稳定、不可逆的 HMAC-SHA256 十六进制标识（64 位小写 hex）。
     */
    public String deriveEmailToken(String rawEmail) {
        String normalized = AccountIdentifierUtils.normalizeEmail(rawEmail);
        if (normalized.isEmpty()) {
            return "";
        }

        String effectiveSecret = resolveEffectiveSecret(normalized);
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(effectiveSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal((DOMAIN_SEPARATOR + normalized).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 algorithm unavailable", e);
        }
    }

    /** 发送分布式锁 Key：{@code lock:mail:send:<hmac>} */
    public String buildSendLockKey(String rawEmail) {
        return "lock:mail:send:" + deriveEmailToken(rawEmail);
    }

    /** 跨用途 60 秒邮箱冷却 Key（Redis String + PX）：{@code rl:mail:email:cd:<hmac>} */
    public String buildEmailCooldownKey(String rawEmail) {
        return "rl:mail:email:cd:" + deriveEmailToken(rawEmail);
    }

    /** 单邮箱小时滑动窗口 Key（Redis ZSET）：{@code rl:mail:sw:email:h:<hmac>} */
    public String buildEmailHourKey(String rawEmail) {
        return "rl:mail:sw:email:h:" + deriveEmailToken(rawEmail);
    }

    /** 单邮箱 24 小时滑动窗口 Key（Redis ZSET）：{@code rl:mail:sw:email:d:<hmac>} */
    public String buildEmailDayKey(String rawEmail) {
        return "rl:mail:sw:email:d:" + deriveEmailToken(rawEmail);
    }

    /** 验证码加盐哈希摘要 Key：{@code auth:email_code:<purpose>:<hmac>} */
    public String buildVerificationCodeKey(String purposeName, String rawEmail) {
        return "auth:email_code:" + purposeName + ":" + deriveEmailToken(rawEmail);
    }

    /** 验证码错误次数计数 Key：{@code auth:email_code_fail:<purpose>:<hmac>} */
    public String buildVerificationFailKey(String purposeName, String rawEmail) {
        return "auth:email_code_fail:" + purposeName + ":" + deriveEmailToken(rawEmail);
    }

    public boolean isConfigured() {
        return findConfigProblem(hmacSecret, jwtSecret, isProdProfile()) == null;
    }

    private String resolveEffectiveSecret(String normalizedEmail) {
        String problem = findConfigProblem(hmacSecret, jwtSecret, isProdProfile());
        if (problem == null) {
            return hmacSecret.trim();
        }
        boolean mustFailClosed = isProdProfile() || failClosedOnRedisError || environment != null;
        if (mustFailClosed) {
            log.error("MAIL_REDIS_KEY_HMAC_SECRET 未就绪，触发邮件安全 fail-closed 拒绝 target={} reason={}",
                    AccountIdentifierUtils.maskEmail(normalizedEmail), problem);
            throw new MailSecurityUnavailableException("系统邮件安全校验服务暂不可用，请稍后再试");
        }
        return POJO_NON_PROD_UNIT_SECRET;
    }

    private boolean isProdProfile() {
        return environment != null && Arrays.asList(environment.getActiveProfiles()).contains("prod");
    }

    static String findConfigProblem(String rawHmacSecret, String rawJwtSecret, boolean strictProd) {
        String trimmed = rawHmacSecret == null ? "" : rawHmacSecret.trim();
        if (trimmed.isEmpty()) {
            return "未配置独立的 MAIL_REDIS_KEY_HMAC_SECRET（生产环境禁止自动生成临时密钥）";
        }
        String jwtTrimmed = rawJwtSecret == null ? "" : rawJwtSecret.trim();
        if (!jwtTrimmed.isEmpty() && trimmed.equals(jwtTrimmed)) {
            return "MAIL_REDIS_KEY_HMAC_SECRET 不允许与 JWT_SECRET 共用";
        }
        if (strictProd) {
            if (trimmed.length() < MIN_SECRET_LENGTH) {
                return "生产环境 MAIL_REDIS_KEY_HMAC_SECRET 长度不足 32 位";
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("test-")
                    || lower.startsWith("dev-")
                    || lower.startsWith("change-me")
                    || lower.contains("placeholder")) {
                return "生产环境禁止使用测试/占位 MAIL_REDIS_KEY_HMAC_SECRET";
            }
        }
        return null;
    }
}
