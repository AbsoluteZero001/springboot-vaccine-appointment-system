package com.springboot.vaccineappointmentsystem.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 邮箱验证码服务。
 *
 * <p>验证码保存在进程内存中（与 {@link LoginAttemptService} 保持一致，不依赖 Redis 可用性），
 * 多实例部署时需改为 Redis 共享存储。默认策略：10 分钟有效、60 秒内不可重发、
 * 单邮箱每小时最多 5 次、单 IP 每小时最多 20 次、单个验证码最多尝试 5 次。</p>
 */
@Service
public class EmailVerificationService {

    /** 常用邮箱格式校验（支持 QQ、163、126、Outlook、Hotmail、Gmail、iCloud 及企业/国际化邮箱） */
    private static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9](?:[A-Za-z0-9\\-]*[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9\\-]*[A-Za-z0-9])?)*"
                    + "\\.(?:[A-Za-z]{2,}|xn--[A-Za-z0-9]+)$");

    private static final int CODE_LENGTH = 6;
    private static final int MAX_VERIFY_ATTEMPTS = 5;
    private static final long HOUR_MS = 3600_000L;
    private static final int MAX_ENTRIES_BEFORE_CLEANUP = 5000;

    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, CodeEntry> codes = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, QuotaBucket> emailQuota = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, QuotaBucket> ipQuota = new ConcurrentHashMap<>();

    @Value("${app.mail.code-expire-seconds:600}")
    private long codeExpireSeconds;

    @Value("${app.mail.resend-interval-seconds:60}")
    private long resendIntervalSeconds;

    @Value("${app.mail.max-sends-per-hour:5}")
    private int maxSendsPerHour;

    @Value("${app.mail.max-sends-per-ip-per-hour:20}")
    private int maxSendsPerIpPerHour;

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
     * 生成并暂存验证码（真正发信由 {@link MailService} 完成）。
     * 发信失败时调用 {@link #discard(String, String)} 回滚验证码与配额。
     */
    public SendCodeResult createCode(String rawEmail, String clientIp) {
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return SendCodeResult.fail("邮箱不能为空", 0);
        }
        if (!isValidEmail(email)) {
            return SendCodeResult.fail("邮箱格式不正确，请填写真实可收信的邮箱", 0);
        }

        long now = System.currentTimeMillis();
        cleanupIfNeeded(now);

        // 同一邮箱重发冷却
        CodeEntry existing = codes.get(email);
        if (existing != null && !existing.isExpired(now) && existing.sentAt > 0) {
            long waitSeconds = ceilSeconds(existing.sentAt + resendIntervalSeconds * 1000 - now);
            if (waitSeconds > 0) {
                return SendCodeResult.fail("验证码已发送，请 " + waitSeconds + " 秒后再试", waitSeconds);
            }
        }

        // 单邮箱每小时发送次数
        if (!takeQuota(emailQuota, email, maxSendsPerHour, now)) {
            long wait = quotaResetSeconds(emailQuota, email, now);
            return SendCodeResult.fail("该邮箱发送次数过多，请 " + Math.max(1, wait / 60) + " 分钟后再试", wait);
        }

        // 单 IP 每小时发送次数
        if (clientIp != null && !clientIp.isBlank() && !takeQuota(ipQuota, clientIp, maxSendsPerIpPerHour, now)) {
            refundQuota(emailQuota, email, now);
            long wait = quotaResetSeconds(ipQuota, clientIp, now);
            return SendCodeResult.fail("当前网络请求过于频繁，请稍后再试", wait);
        }

        String code = generateCode();
        codes.put(email, new CodeEntry(code, now + codeExpireSeconds * 1000, now));
        return SendCodeResult.ok(code, resendIntervalSeconds, (int) codeExpireSeconds);
    }

    /** 发信失败时回滚：删除验证码并退回已占用的配额，让用户可以直接重试。 */
    public void discard(String rawEmail, String clientIp) {
        codes.remove(normalize(rawEmail));
        long now = System.currentTimeMillis();
        refundQuota(emailQuota, normalize(rawEmail), now);
        if (clientIp != null && !clientIp.isBlank()) {
            refundQuota(ipQuota, clientIp, now);
        }
    }

    /** 校验并消费验证码，成功后验证码立即失效（一次性、线程安全）。 */
    public VerifyResult verifyAndConsume(String rawEmail, String rawCode) {
        String email = normalize(rawEmail);
        if (email.isEmpty()) {
            return VerifyResult.fail("邮箱不能为空");
        }
        String code = rawCode == null ? "" : rawCode.trim();
        if (code.isEmpty()) {
            return VerifyResult.fail("请输入邮箱验证码");
        }

        long now = System.currentTimeMillis();
        CodeEntry entry = codes.get(email);
        if (entry == null) {
            return VerifyResult.fail("请先获取邮箱验证码");
        }
        synchronized (entry) {
            if (entry.consumed) {
                return VerifyResult.fail("请先获取邮箱验证码");
            }
            if (entry.isExpired(now)) {
                codes.remove(email, entry);
                return VerifyResult.fail("验证码已过期，请重新获取");
            }
            if (!entry.code.equals(code)) {
                entry.attempts++;
                if (entry.attempts >= MAX_VERIFY_ATTEMPTS) {
                    entry.consumed = true;
                    codes.remove(email, entry);
                    return VerifyResult.fail("验证码错误次数过多，请重新获取");
                }
                return VerifyResult.fail("验证码不正确，还可尝试 " + (MAX_VERIFY_ATTEMPTS - entry.attempts) + " 次");
            }

            entry.consumed = true;
            codes.remove(email, entry);
            return VerifyResult.ok();
        }
    }

    /** 邮箱脱敏展示：tangjinjie@ganlion.cc → t***e@ganlion.cc */
    public static String maskEmail(String rawEmail) {
        String email = normalize(rawEmail);
        int at = email.indexOf('@');
        if (at <= 0) {
            return email;
        }
        String local = email.substring(0, at);
        String domain = email.substring(at);
        if (local.length() <= 1) {
            return "*" + domain;
        }
        if (local.length() == 2) {
            return local.charAt(0) + "*" + domain;
        }
        return local.charAt(0) + "***" + local.charAt(local.length() - 1) + domain;
    }

    public static String normalize(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isValidEmail(String email) {
        return email != null && email.length() <= 100 && EMAIL_PATTERN.matcher(email).matches();
    }

    // ── 内部实现 ────────────────────────────────────────────────

    private String generateCode() {
        StringBuilder sb = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            sb.append(random.nextInt(10));
        }
        return sb.toString();
    }

    private boolean takeQuota(ConcurrentHashMap<String, QuotaBucket> buckets, String key, int limit, long now) {
        QuotaBucket bucket = buckets.computeIfAbsent(key, k -> new QuotaBucket(now));
        synchronized (bucket) {
            if (now - bucket.windowStart >= HOUR_MS) {
                bucket.windowStart = now;
                bucket.count = 0;
            }
            if (bucket.count >= limit) {
                return false;
            }
            bucket.count++;
            return true;
        }
    }

    private void refundQuota(ConcurrentHashMap<String, QuotaBucket> buckets, String key, long now) {
        QuotaBucket bucket = buckets.get(key);
        if (bucket == null) {
            return;
        }
        synchronized (bucket) {
            if (now - bucket.windowStart < HOUR_MS && bucket.count > 0) {
                bucket.count--;
            }
        }
    }

    private long quotaResetSeconds(ConcurrentHashMap<String, QuotaBucket> buckets, String key, long now) {
        QuotaBucket bucket = buckets.get(key);
        if (bucket == null) {
            return 0;
        }
        synchronized (bucket) {
            return ceilSeconds(bucket.windowStart + HOUR_MS - now);
        }
    }

    private long ceilSeconds(long ms) {
        return ms <= 0 ? 0 : (ms + 999) / 1000;
    }

    private void cleanupIfNeeded(long now) {
        if (codes.size() < MAX_ENTRIES_BEFORE_CLEANUP) {
            return;
        }
        codes.entrySet().removeIf(e -> e.getValue().isExpired(now));
        emailQuota.entrySet().removeIf(e -> now - e.getValue().windowStart >= HOUR_MS);
        ipQuota.entrySet().removeIf(e -> now - e.getValue().windowStart >= HOUR_MS);
    }

    private static final class CodeEntry {
        private final String code;
        private final long expireAt;
        private final long sentAt;
        private int attempts;
        private boolean consumed;

        CodeEntry(String code, long expireAt, long sentAt) {
            this.code = code;
            this.expireAt = expireAt;
            this.sentAt = sentAt;
        }

        boolean isExpired(long now) {
            return now >= expireAt;
        }
    }

    private static final class QuotaBucket {
        private long windowStart;
        private int count;

        QuotaBucket(long windowStart) {
            this.windowStart = windowStart;
        }
    }
}
