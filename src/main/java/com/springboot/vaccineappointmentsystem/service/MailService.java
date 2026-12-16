package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.service.EmailVerificationService.VerificationPurpose;
import com.springboot.vaccineappointmentsystem.service.mail.EmailMessage;
import com.springboot.vaccineappointmentsystem.service.mail.EmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.BatchRateLimitDecision;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaMode;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaSpec;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 邮件发送业务服务（验证码推送 + 实际 SES 发送额度控制 + 异常熔断保护 + 发送审计）。
 *
 * <p>业务层仅依赖统一的 {@link EmailProvider} 接口（默认复用腾讯云 SES 官方 SDK），
 * 所有邮件均由系统统一发件身份向动态收件邮箱投递，日志与异常绝不泄露密钥或验证码明文。
 * 实际 SES 发送额度（{@code rl:mail:ses:global:*}）仅在真正准备调用下游发信提供商前原子扣减，
 * 且发送失败后不退回额度，防止通过失败退款无限重试。</p>
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private static final String FRIENDLY_UNAVAILABLE_MSG = "系统邮件服务暂不可用，请稍后再试或联系管理员";
    private static final String CIRCUIT_KEY = "cb:mail:ses:open";
    private static final String FAIL_WINDOW_KEY = "cb:mail:ses:fails";

    private final Map<String, EmailProvider> providers;

    @Autowired(required = false)
    private RateLimitService rateLimitService;

    @Autowired(required = false)
    private SecurityAuditService securityAuditService;

    @Value("${app.mail.enabled:true}")
    private boolean enabled = true;

    @Value("${app.mail.provider:tencent}")
    private String providerType = "tencent";

    @Value("${app.mail.code-expire-seconds:600}")
    private int defaultExpireSeconds = 600;

    @Value("${app.mail.global-max-sends-per-minute:30}")
    private int globalMaxSendsPerMinute = 30;

    @Value("${app.mail.global-max-sends-per-hour:100}")
    private int globalMaxSendsPerHour = 100;

    @Value("${app.mail.global-max-sends-per-day:200}")
    private int globalMaxSendsPerDay = 200;

    @Value("${app.mail.fail-closed-on-redis-error:true}")
    private boolean failClosedOnRedisError = true;

    @Value("${app.mail.circuit-breaker-failure-threshold:5}")
    private int circuitBreakerFailureThreshold = 5;

    @Value("${app.mail.circuit-breaker-cooldown-seconds:300}")
    private long circuitBreakerCooldownSeconds = 300;

    public MailService(List<EmailProvider> emailProviders) {
        Map<String, EmailProvider> map = new LinkedHashMap<>();
        if (emailProviders != null) {
            for (EmailProvider provider : emailProviders) {
                if (provider != null && provider.getProviderType() != null) {
                    map.put(provider.getProviderType().trim().toLowerCase(Locale.ROOT), provider);
                }
            }
        }
        this.providers = Collections.unmodifiableMap(map);
    }

    /** 当前启用的邮件服务提供商配置是否完整可用。 */
    public boolean isConfigured() {
        if (!enabled) {
            return false;
        }
        EmailProvider provider = resolveActiveProvider();
        return provider != null && provider.isConfigured();
    }

    /** 当前配置的邮件提供商标识（如 tencent / smtp）。 */
    public String getActiveProviderType() {
        return providerType == null ? "" : providerType.trim().toLowerCase(Locale.ROOT);
    }

    /** 返回脱敏后的邮件服务配置完整性状态（不含 SecretId、SecretKey、密码或验证码）。 */
    public Map<String, Object> getConfigurationStatus() {
        String activeProvider = getActiveProviderType();
        EmailProvider provider = resolveActiveProvider();
        boolean configured = enabled && provider != null && provider.isConfigured();

        List<String> missingFields;
        if (!enabled) {
            missingFields = List.of("MAIL_ENABLED=false");
        } else if (provider == null) {
            missingFields = List.of("provider:" + activeProvider);
        } else {
            missingFields = provider.getMissingConfigFields();
        }

        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", enabled);
        status.put("activeProvider", activeProvider);
        status.put("providerRegistered", provider != null);
        status.put("configured", configured);
        status.put("circuitBreakerOpen", isCircuitOpenSafe());
        status.put("missingFields", missingFields);
        status.put("details", provider != null ? provider.getSanitizedConfigSummary() : Map.of());
        return Collections.unmodifiableMap(status);
    }

    public void sendVerificationCode(String email, String code) {
        sendVerificationCode(email, code, defaultExpireSeconds);
    }

    public void sendVerificationCode(String email, String code, int expireSeconds) {
        sendVerificationCode(VerificationPurpose.REGISTER, email, code, expireSeconds, null);
    }

    /**
     * 按场景发送验证码邮件（注册 / 密码重置 / 邮箱绑定等）。
     *
     * @param purpose       验证码用途
     * @param email         动态收件邮箱地址
     * @param code          6 位数字验证码（仅瞬时用于构建模板参数，不写入日志与持久层）
     * @param expireSeconds 有效期（秒）
     * @param clientIp      客户端 IP（用于异常监控统计，可为空）
     */
    public void sendVerificationCode(VerificationPurpose purpose, String email, String code,
                                     int expireSeconds, String clientIp) {
        VerificationPurpose effectivePurpose = purpose == null ? VerificationPurpose.REGISTER : purpose;
        String recipient = EmailVerificationService.normalize(email);
        if (recipient.isEmpty() || !EmailVerificationService.isValidEmail(recipient)) {
            throw new MailDeliveryException(MailErrorType.INVALID_ADDRESS, "邮箱格式不正确，请填写真实可收信的邮箱");
        }
        if (code == null || code.trim().isEmpty()) {
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码生成异常，请稍后重试");
        }

        if (!enabled) {
            log.warn("系统邮件功能已关闭（app.mail.enabled=false），无法发送验证码至 {}",
                    EmailVerificationService.maskEmail(recipient));
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        if (isCircuitOpenStrict()) {
            log.warn("邮件服务熔断保护生效中，已暂停发送至 {}", EmailVerificationService.maskEmail(recipient));
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_FAIL, clientIp, recipient, false,
                    "Mail circuit breaker open");
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "系统邮件服务保护性限流中，请稍后再试");
        }

        EmailProvider provider = resolveActiveProvider();
        if (provider == null || !provider.isConfigured()) {
            if (provider == null) {
                log.error("未找到类型为 [{}] 的邮件服务提供商，可用提供商: {}", getActiveProviderType(), providers.keySet());
            } else {
                log.warn("邮件服务提供商 [{}] 配置不完整，missing={}",
                        getActiveProviderType(), provider.getMissingConfigFields());
            }
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        // 仅在确认即将实际调用下游发送提供商时，原子检查并扣减实际 SES 发送额度（失败不退回）
        acquireActualSesSendQuota(recipient, clientIp);

        int effectiveExpireSeconds = expireSeconds > 0 ? expireSeconds : defaultExpireSeconds;
        int expireMinutes = Math.max(1, effectiveExpireSeconds / 60);
        String cleanCode = code.trim();

        EmailMessage message = new EmailMessage(
                recipient,
                effectivePurpose.getMailSubject(),
                buildPlainText(effectivePurpose, cleanCode, expireMinutes),
                buildHtml(effectivePurpose, cleanCode, expireMinutes),
                Map.of("code", cleanCode)
        );
        try {
            provider.send(message);
            resetCircuitFailures();
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_SENT, clientIp, recipient, true,
                    "purpose=" + effectivePurpose.name() + ",provider=" + getActiveProviderType());
        } catch (MailDeliveryException e) {
            handleProviderFailure(recipient, clientIp, effectivePurpose, e.getErrorType());
            throw e;
        } catch (RuntimeException e) {
            handleProviderFailure(recipient, clientIp, effectivePurpose, MailErrorType.SEND_FAILED);
            throw e;
        }
    }

    private void acquireActualSesSendQuota(String recipient, String clientIp) {
        if (rateLimitService == null) {
            return;
        }
        List<QuotaSpec> specs = new ArrayList<>(3);
        if (globalMaxSendsPerMinute > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:ses:global:m", globalMaxSendsPerMinute, Duration.ofMinutes(1), "ses_global_min", QuotaMode.SLIDING_ZSET));
        }
        if (globalMaxSendsPerHour > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:ses:global:h", globalMaxSendsPerHour, Duration.ofHours(1), "ses_global_hour", QuotaMode.SLIDING_ZSET));
        }
        if (globalMaxSendsPerDay > 0) {
            specs.add(new QuotaSpec(
                    "rl:mail:sw:ses:global:d", globalMaxSendsPerDay, Duration.ofDays(1), "ses_global_day", QuotaMode.SLIDING_ZSET));
        }
        if (specs.isEmpty()) {
            return;
        }
        BatchRateLimitDecision decision = rateLimitService.tryAcquireAll(specs, failClosedOnRedisError);
        if (!decision.allowed()) {
            log.warn("触发实际 SES 全局发送保护限流 dimension={} to={}",
                    decision.rejectedLabel(), EmailVerificationService.maskEmail(recipient));
            recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, recipient, false,
                    "Actual SES quota exceeded: " + decision.rejectedLabel());
            throw new MailDeliveryException(
                    MailErrorType.SEND_FAILED,
                    "系统邮件发送保护性限流中，请稍后再试",
                    decision.retryAfterSeconds()
            );
        }
    }

    private boolean isCircuitOpenStrict() {
        return rateLimitService != null && rateLimitService.getFlag(CIRCUIT_KEY, failClosedOnRedisError) != null;
    }

    private boolean isCircuitOpenSafe() {
        return rateLimitService != null && rateLimitService.getFlag(CIRCUIT_KEY, false) != null;
    }

    private void handleProviderFailure(String recipient, String clientIp,
                                       VerificationPurpose purpose, MailErrorType errorType) {
        recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_FAIL, clientIp, recipient, false,
                "purpose=" + purpose.name() + ",errorType=" + errorType.name());
        if (rateLimitService == null || errorType == MailErrorType.INVALID_ADDRESS) {
            return;
        }
        if (circuitBreakerFailureThreshold > 0) {
            try {
                long fails = rateLimitService.increment(FAIL_WINDOW_KEY, Duration.ofMinutes(5), false);
                if (fails >= circuitBreakerFailureThreshold) {
                    rateLimitService.setFlag(CIRCUIT_KEY, "1",
                            Duration.ofSeconds(Math.max(30L, circuitBreakerCooldownSeconds)), false);
                    log.error("邮件发送短时间内连续异常 ({} 次)，触发自动暂停保护 {} 秒",
                            fails, circuitBreakerCooldownSeconds);
                    recordAudit(SecurityAuditService.EVENT_CIRCUIT_BREAKER, clientIp, recipient, false,
                            "SES/Mail circuit breaker opened after " + fails + " failures");
                }
            } catch (RuntimeException e) {
                log.warn("更新邮件熔断计数器异常: {}", e.getMessage());
            }
        }
    }

    private void resetCircuitFailures() {
        if (rateLimitService != null) {
            rateLimitService.delete(FAIL_WINDOW_KEY);
        }
    }

    private void recordAudit(String eventType, String clientIp, String recipient, boolean success, String detail) {
        if (securityAuditService != null) {
            securityAuditService.recordEvent(eventType, clientIp, recipient, null, success, detail);
        }
    }

    private EmailProvider resolveActiveProvider() {
        String key = getActiveProviderType();
        if (key.isEmpty()) {
            return null;
        }
        return providers.get(key);
    }

    private String buildPlainText(VerificationPurpose purpose, String code, int expireMinutes) {
        return "您好！\n\n"
                + "您正在进行疫苗预约系统「" + purpose.getSceneLabel() + "」操作，本次邮箱验证码为：" + code + "\n"
                + "验证码 " + expireMinutes + " 分钟内有效，请勿泄露给他人。\n\n"
                + "如果这不是您本人的操作，请忽略本邮件。\n\n"
                + "疫苗预约系统";
    }

    private String buildHtml(VerificationPurpose purpose, String code, int expireMinutes) {
        return "<div style=\"margin:0;padding:24px;background:#f4f7fb;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','Microsoft YaHei',sans-serif;\">"
                + "<div style=\"max-width:520px;margin:0 auto;background:#ffffff;border-radius:16px;overflow:hidden;box-shadow:0 8px 24px rgba(15,23,42,0.08);\">"
                + "<div style=\"background:linear-gradient(135deg,#4361ee,#4cc9f0);padding:26px 28px;color:#fff;\">"
                + "<div style=\"font-size:18px;font-weight:700;letter-spacing:0.5px;\">疫苗预约系统</div>"
                + "<div style=\"font-size:13px;opacity:0.85;margin-top:6px;\">国家免疫规划信息平台 · " + purpose.getSceneLabel() + "</div>"
                + "</div>"
                + "<div style=\"padding:28px;\">"
                + "<p style=\"margin:0 0 10px;font-size:15px;color:#1f2937;\">您好！</p>"
                + "<p style=\"margin:0 0 22px;font-size:14px;color:#4b5563;line-height:1.7;\">您正在进行「" + purpose.getSceneLabel() + "」，请在页面中输入以下验证码完成验证：</p>"
                + "<div style=\"text-align:center;margin:0 0 22px;\">"
                + "<span style=\"display:inline-block;padding:14px 30px;font-size:30px;font-weight:700;letter-spacing:10px;color:#4361ee;background:#eef2ff;border:1px dashed #c7d2fe;border-radius:12px;\">" + code + "</span>"
                + "</div>"
                + "<p style=\"margin:0 0 18px;font-size:13px;color:#6b7280;line-height:1.7;\">验证码 <strong style=\"color:#ef4444;\">" + expireMinutes + " 分钟</strong>内有效，仅可使用一次。请勿将验证码转发或告知他人，工作人员不会向您索要验证码。</p>"
                + "<div style=\"border-top:1px solid #eef2f7;padding-top:16px;font-size:12px;color:#9ca3af;line-height:1.7;\">"
                + "如果这不是您本人的操作，请忽略本邮件。"
                + "</div>"
                + "</div>"
                + "</div>"
                + "<div style=\"max-width:520px;margin:14px auto 0;text-align:center;font-size:11px;color:#9ca3af;\">此邮件由系统自动发送，请勿直接回复</div>"
                + "</div>";
    }
}
