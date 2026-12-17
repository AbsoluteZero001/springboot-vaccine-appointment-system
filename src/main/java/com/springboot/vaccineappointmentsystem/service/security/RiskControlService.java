package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 注册机行为风险评分与临时邮箱识别服务（0~100 综合评分 + 可配置权重 + 共享 NAT 人机恢复）。
 *
 * <p>设计约束：</p>
 * <ul>
 *   <li>绝不单独依赖 User-Agent 或 deviceId 永久封禁用户；</li>
 *   <li>仅使用单 IP 级别短期计数与临时限制，绝不封禁 /24 等网段；</li>
 *   <li>共享 NAT / 校园网 / 运营商网络下的正常用户通过人机验证后自动恢复访问；</li>
 *   <li>Redis Key 中的邮箱标识复用 {@link MailRedisKeyService} HMAC 摘要，不保存明文邮箱。</li>
 * </ul>
 */
@Service
public class RiskControlService {

    private static final Logger log = LoggerFactory.getLogger(RiskControlService.class);
    private static final Duration EMAIL_SET_WINDOW = Duration.ofMinutes(10);
    private static final Duration UNREG_SEND_WINDOW = Duration.ofHours(1);
    private static final Duration REG_FAIL_WINDOW = Duration.ofMinutes(15);
    private static final Duration DEVICE_EMAIL_WINDOW = Duration.ofHours(1);

    @Autowired(required = false)
    private SecurityProperties securityProperties;

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Autowired(required = false)
    private RateLimitService rateLimitService;

    @Autowired(required = false)
    private MailRedisKeyService mailRedisKeyService;

    private final ConcurrentHashMap<String, Set<String>> localEmailSets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> localSetExpireAt = new ConcurrentHashMap<>();

    public enum RiskLevel {
        LOW,
        MEDIUM,
        HIGH
    }

    public record RiskAssessment(
            int score,
            RiskLevel level,
            boolean challengeRequired,
            boolean temporarilyBlocked,
            boolean disposableEmail,
            long blockRetryAfterSeconds,
            List<String> triggeredSignals
    ) {
        public static RiskAssessment allowLow() {
            return new RiskAssessment(0, RiskLevel.LOW, false, false, false, 0, List.of());
        }
    }

    public boolean isEnabled() {
        return securityProperties == null || securityProperties.getRiskControl().isEnabled();
    }

    /**
     * 检查邮箱域名是否为一次性/临时邮箱（仅用于注册与发码拦截，不影响正常登录）。
     */
    public boolean isDisposableEmail(String rawEmail) {
        String normalized = AccountIdentifierUtils.normalizeEmail(rawEmail);
        int at = normalized.indexOf('@');
        if (at <= 0 || at == normalized.length() - 1) {
            return false;
        }
        String domain = normalized.substring(at + 1).toLowerCase(Locale.ROOT);
        List<String> rules = cfg().getDisposableEmailDomains();
        if (rules == null || rules.isEmpty()) {
            return false;
        }
        for (String rule : rules) {
            if (rule == null || rule.isBlank()) {
                continue;
            }
            String cleanRule = rule.trim().toLowerCase(Locale.ROOT);
            if (domain.equals(cleanRule) || domain.endsWith("." + cleanRule)) {
                return true;
            }
        }
        return false;
    }

    public boolean shouldBlockDisposableEmail() {
        return isEnabled() && cfg().isBlockDisposableEmail();
    }

    /** 记录发码尝试相关信号（不同邮箱数、未完成注册累积数、设备切换邮箱数）。 */
    public void recordEmailCodeSignal(String clientIp, String normalizedEmail, String deviceId) {
        if (!isEnabled()) {
            return;
        }
        String emailToken = deriveSafeEmailToken(normalizedEmail);
        if (clientIp != null && !clientIp.isBlank() && emailToken != null) {
            addToBoundedSet("risk:ip:emails:" + clientIp.trim(), emailToken, EMAIL_SET_WINDOW);
            limiter().increment("risk:ip:unreg:" + clientIp.trim(), UNREG_SEND_WINDOW);
        }
        if (deviceId != null && !deviceId.isBlank() && emailToken != null) {
            addToBoundedSet("risk:dev:emails:" + shortSha256(deviceId.trim()), emailToken, DEVICE_EMAIL_WINDOW);
        }
    }

    /** 记录注册失败信号（仅在注册拒绝时调用）。 */
    public void recordRegisterFailure(String clientIp, String normalizedEmail, String deviceId) {
        if (!isEnabled()) {
            return;
        }
        if (clientIp != null && !clientIp.isBlank()) {
            limiter().increment("risk:ip:regfail:" + clientIp.trim(), REG_FAIL_WINDOW);
        }
        String emailToken = deriveSafeEmailToken(normalizedEmail);
        if (deviceId != null && !deviceId.isBlank() && emailToken != null) {
            addToBoundedSet("risk:dev:emails:" + shortSha256(deviceId.trim()), emailToken, DEVICE_EMAIL_WINDOW);
        }
    }

    /** 注册成功后消减“只发码不注册”与注册失败风险信号。 */
    public void recordRegisterSuccess(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return;
        }
        String ip = clientIp.trim();
        limiter().decrement("risk:ip:unreg:" + ip);
        limiter().delete("risk:ip:regfail:" + ip);
    }

    /**
     * 共享 NAT 用户在完成一次有效人机验证后，解除临时风险阻断并授予短暂人机信任通行。
     */
    public void grantNatHumanPass(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return;
        }
        String ip = clientIp.trim();
        limiter().delete("risk:blk:ip:" + ip);
        limiter().delete("risk:ip:regfail:" + ip);
        limiter().delete("risk:ip:unreg:" + ip);
        long passSec = Math.max(60L, cfg().getNatPassSeconds());
        limiter().setFlag("risk:nat:pass:" + ip, "1", Duration.ofSeconds(passSec));
    }

    public boolean hasActiveNatPass(String clientIp) {
        if (clientIp == null || clientIp.isBlank()) {
            return false;
        }
        return limiter().getFlag("risk:nat:pass:" + clientIp.trim()) != null;
    }

    /** 对当前请求进行综合风险评估（不单凭 User-Agent / deviceId 封禁）。 */
    public RiskAssessment evaluate(String clientIp, String rawEmail, String deviceId, String userAgent) {
        if (!isEnabled()) {
            return RiskAssessment.allowLow();
        }
        SecurityProperties.RiskControl rc = cfg();
        String ip = clientIp == null ? "" : clientIp.trim();
        String normalizedEmail = AccountIdentifierUtils.normalizeEmail(rawEmail);
        List<String> signals = new ArrayList<>();
        int score = 0;

        boolean tempBlocked = false;
        long blkTtl = 0L;
        if (!ip.isEmpty() && limiter().getFlag("risk:blk:ip:" + ip) != null) {
            tempBlocked = true;
            blkTtl = Math.max(1L, limiter().getRemainingTtlSeconds("risk:blk:ip:" + ip));
            signals.add("ACTIVE_TEMP_BLOCK");
        }

        // 1. 同 IP 短时间请求大量不同邮箱 (+25)
        if (!ip.isEmpty()) {
            long distinctIpEmails = getSetSize("risk:ip:emails:" + ip);
            if (distinctIpEmails >= rc.getIpDistinctEmailsThreshold()) {
                score += rc.getIpDistinctEmailsScore();
                signals.add("IP_MULTI_EMAILS");
            }

            // 2. 多次发码始终不完成注册 (+30)
            long unregSends = limiter().getCount("risk:ip:unreg:" + ip);
            if (unregSends >= rc.getSendWithoutRegisterThreshold()) {
                score += rc.getSendWithoutRegisterScore();
                signals.add("SEND_WITHOUT_REGISTER");
            }

            // 3. 高频注册失败 (+25)
            long regFails = limiter().getCount("risk:ip:regfail:" + ip);
            if (regFails >= rc.getRegisterFailThreshold()) {
                score += rc.getHighRegisterFailScore();
                signals.add("HIGH_REGISTER_FAILURES");
            }
        }

        // 4. 同设备异常切换邮箱 (+15)
        if (deviceId != null && !deviceId.isBlank()) {
            long devEmails = getSetSize("risk:dev:emails:" + shortSha256(deviceId.trim()));
            if (devEmails >= rc.getDeviceEmailSwitchThreshold()) {
                score += rc.getDeviceEmailSwitchScore();
                signals.add("DEVICE_EMAIL_SWITCH");
            }
        }

        // 5. 随机邮箱前缀特征 (+20)
        if (!normalizedEmail.isEmpty() && isRandomEmailPrefix(normalizedEmail)) {
            score += rc.getRandomEmailPrefixScore();
            signals.add("RANDOM_EMAIL_PREFIX");
        }

        // 6. 临时邮箱域名 (+60)
        boolean disposable = !normalizedEmail.isEmpty() && isDisposableEmail(normalizedEmail);
        if (disposable) {
            score += rc.getDisposableEmailScore();
            signals.add("DISPOSABLE_EMAIL");
        }

        // 7. 缺少或异常自动化 User-Agent (+10，仅作辅助加权)
        if (isMissingOrAnomalousUserAgent(userAgent)) {
            score += rc.getMissingOrAnomalousUserAgentScore();
            signals.add("ANOMALOUS_USER_AGENT");
        }

        int boundedScore = Math.max(0, Math.min(100, score));
        // 若共享 NAT 用户刚通过人机验证，对除临时邮箱以外的非硬限流临时阻断给予恢复减免
        boolean natTrusted = !disposable && !ip.isEmpty() && hasActiveNatPass(ip);
        if (natTrusted && tempBlocked) {
            tempBlocked = false;
            blkTtl = 0L;
        }

        RiskLevel level;
        boolean challenge;
        boolean blockNow = tempBlocked;

        if (boundedScore >= rc.getBlockThreshold() && !natTrusted) {
            level = RiskLevel.HIGH;
            challenge = true;
            blockNow = true;
            if (!ip.isEmpty() && !tempBlocked) {
                long cooldownSec = Math.max(30L, rc.getBlockCooldownSeconds());
                limiter().setFlag("risk:blk:ip:" + ip, "1", Duration.ofSeconds(cooldownSec));
                blkTtl = cooldownSec;
                log.warn("触发单 IP 高风险临时限制 score={} ip={} cooldown={}s signals={}",
                        boundedScore, ip, cooldownSec, String.join(",", signals));
            }
        } else if (boundedScore >= rc.getChallengeThreshold() && !natTrusted) {
            level = RiskLevel.MEDIUM;
            challenge = true;
        } else {
            level = natTrusted && boundedScore >= rc.getChallengeThreshold() ? RiskLevel.MEDIUM : RiskLevel.LOW;
            challenge = false;
        }

        return new RiskAssessment(boundedScore, level, challenge, blockNow, disposable, blkTtl,
                Collections.unmodifiableList(signals));
    }

    /** 判断本地段（@ 之前）是否为疑似注册机生成的随机字符串。 */
    static boolean isRandomEmailPrefix(String normalizedEmail) {
        int at = normalizedEmail.indexOf('@');
        if (at <= 0) {
            return false;
        }
        String local = normalizedEmail.substring(0, at);
        String domain = normalizedEmail.substring(at + 1);
        // QQ 号纯数字邮箱属于中国常见正常账号，不判为随机前缀
        if ("qq.com".equals(domain) && local.matches("\\d{5,12}")) {
            return false;
        }
        if (local.length() < 11) {
            return false;
        }
        int transitions = 0;
        int digits = 0;
        int vowels = 0;
        int letters = 0;
        int prevType = -1;
        for (int i = 0; i < local.length(); i++) {
            char c = local.charAt(i);
            int type;
            if (c >= '0' && c <= '9') {
                type = 1;
                digits++;
            } else if (c >= 'a' && c <= 'z') {
                type = 2;
                letters++;
                if (c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u') {
                    vowels++;
                }
            } else {
                // 忽略 _ . - + 等常见邮箱分隔符，避免将 zhang_1998_01@qq.com 误判为随机前缀
                continue;
            }
            if (prevType != -1 && type != prevType) {
                transitions++;
            }
            prevType = type;
        }
        // 高频率字母-数字交替（如 bot9x2k7p4m1）或超长混合高辅音熵
        if (digits >= 4 && letters >= 4 && transitions >= 5) {
            return true;
        }
        if (local.length() >= 14 && letters >= 10 && digits >= 3 && vowels <= 2) {
            return true;
        }
        return false;
    }

    static boolean isMissingOrAnomalousUserAgent(String ua) {
        if (ua == null || ua.isBlank() || ua.trim().length() < 12) {
            return true;
        }
        String lower = ua.trim().toLowerCase(Locale.ROOT);
        return lower.contains("curl/")
                || lower.contains("wget/")
                || lower.contains("python-requests")
                || lower.contains("aiohttp")
                || lower.contains("go-http-client")
                || lower.contains("java/")
                || lower.contains("apache-httpclient")
                || lower.contains("scrapy")
                || lower.contains("headless");
    }

    private void addToBoundedSet(String key, String member, Duration ttl) {
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForSet().add(key, member);
                redisTemplate.expire(key, ttl);
                return;
            } catch (Exception e) {
                log.debug("Redis risk set fallback key={} reason={}", RateLimitService.redactKeyForLog(key), e.getMessage());
            }
        }
        long now = System.currentTimeMillis();
        localSetExpireAt.compute(key, (k, exp) -> {
            if (exp == null || now >= exp) {
                localEmailSets.remove(key);
                return now + ttl.toMillis();
            }
            return exp;
        });
        localEmailSets.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet()).add(member);
    }

    private long getSetSize(String key) {
        if (redisTemplate != null) {
            try {
                Long size = redisTemplate.opsForSet().size(key);
                return size == null ? 0L : size;
            } catch (Exception e) {
                log.debug("Redis risk set size fallback key={}", RateLimitService.redactKeyForLog(key));
            }
        }
        Long exp = localSetExpireAt.get(key);
        if (exp == null || System.currentTimeMillis() >= exp) {
            localEmailSets.remove(key);
            localSetExpireAt.remove(key);
            return 0L;
        }
        Set<String> set = localEmailSets.get(key);
        return set == null ? 0L : set.size();
    }

    private String deriveSafeEmailToken(String rawEmail) {
        String normalized = AccountIdentifierUtils.normalizeEmail(rawEmail);
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            if (mailRedisKeyService != null && mailRedisKeyService.isConfigured()) {
                return mailRedisKeyService.deriveEmailToken(normalized);
            }
        } catch (RuntimeException ignored) {
        }
        return shortSha256(normalized);
    }

    private static String shortSha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8))).substring(0, 32);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private RateLimitService limiter() {
        if (rateLimitService != null) {
            return rateLimitService;
        }
        rateLimitService = new RateLimitService();
        return rateLimitService;
    }

    private SecurityProperties.RiskControl cfg() {
        return securityProperties != null && securityProperties.getRiskControl() != null
                ? securityProperties.getRiskControl()
                : new SecurityProperties.RiskControl();
    }
}
