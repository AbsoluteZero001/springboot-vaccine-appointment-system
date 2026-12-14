package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.service.mail.EmailMessage;
import com.springboot.vaccineappointmentsystem.service.mail.EmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 邮件发送业务服务（注册邮箱验证码）。
 *
 * <p>业务层仅依赖统一的 {@link EmailProvider} 接口，不直接耦合特定邮件服务商；
 * 通过 {@code app.mail.provider}（默认 {@code smtp}）即可切换底层投递实现，
 * 所有邮件均由系统统一发件身份向动态收件邮箱投递。</p>
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private static final String FRIENDLY_UNAVAILABLE_MSG = "系统邮件服务暂不可用，请稍后再试或联系管理员";

    private final Map<String, EmailProvider> providers;

    @Value("${app.mail.enabled:true}")
    private boolean enabled = true;

    @Value("${app.mail.provider:smtp}")
    private String providerType = "smtp";

    @Value("${app.mail.code-expire-seconds:600}")
    private int defaultExpireSeconds = 600;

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

    /** 当前配置的邮件提供商标识（如 smtp / aliyun / tencent / ses / sendgrid）。 */
    public String getActiveProviderType() {
        return providerType == null ? "" : providerType.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 发送注册验证码邮件（使用默认有效期）。
     *
     * @param email 动态收件邮箱地址
     * @param code  6 位验证码
     */
    public void sendVerificationCode(String email, String code) {
        sendVerificationCode(email, code, defaultExpireSeconds);
    }

    /**
     * 发送注册验证码邮件。
     *
     * @param email         动态收件邮箱地址
     * @param code          6 位验证码
     * @param expireSeconds 有效期（秒）
     * @throws MailDeliveryException 未配置、发件认证失败、地址无效或投递失败时抛出
     */
    public void sendVerificationCode(String email, String code, int expireSeconds) {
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

        EmailProvider provider = resolveActiveProvider();
        if (provider == null) {
            log.error("未找到类型为 [{}] 的邮件服务提供商，可用提供商: {}", getActiveProviderType(), providers.keySet());
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        int effectiveExpireSeconds = expireSeconds > 0 ? expireSeconds : defaultExpireSeconds;
        int expireMinutes = Math.max(1, effectiveExpireSeconds / 60);
        String cleanCode = code.trim();

        EmailMessage message = new EmailMessage(
                recipient,
                "【疫苗预约系统】注册邮箱验证码",
                buildPlainText(cleanCode, expireMinutes),
                buildHtml(cleanCode, expireMinutes),
                Map.of("code", cleanCode, "expireMinutes", String.valueOf(expireMinutes))
        );
        provider.send(message);
    }

    private EmailProvider resolveActiveProvider() {
        String key = getActiveProviderType();
        if (key.isEmpty()) {
            return null;
        }
        return providers.get(key);
    }

    private String buildPlainText(String code, int expireMinutes) {
        return "您好！\n\n"
                + "您正在注册疫苗预约系统账号，本次邮箱验证码为：" + code + "\n"
                + "验证码 " + expireMinutes + " 分钟内有效，请勿泄露给他人。\n\n"
                + "如果这不是您本人的操作，请忽略本邮件，您的邮箱不会被注册。\n\n"
                + "疫苗预约系统";
    }

    private String buildHtml(String code, int expireMinutes) {
        return "<div style=\"margin:0;padding:24px;background:#f4f7fb;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','Microsoft YaHei',sans-serif;\">"
                + "<div style=\"max-width:520px;margin:0 auto;background:#ffffff;border-radius:16px;overflow:hidden;box-shadow:0 8px 24px rgba(15,23,42,0.08);\">"
                + "<div style=\"background:linear-gradient(135deg,#4361ee,#4cc9f0);padding:26px 28px;color:#fff;\">"
                + "<div style=\"font-size:18px;font-weight:700;letter-spacing:0.5px;\">疫苗预约系统</div>"
                + "<div style=\"font-size:13px;opacity:0.85;margin-top:6px;\">国家免疫规划信息平台 · 邮箱验证</div>"
                + "</div>"
                + "<div style=\"padding:28px;\">"
                + "<p style=\"margin:0 0 10px;font-size:15px;color:#1f2937;\">您好！</p>"
                + "<p style=\"margin:0 0 22px;font-size:14px;color:#4b5563;line-height:1.7;\">您正在注册疫苗预约系统账号，请在页面中输入以下验证码完成邮箱验证：</p>"
                + "<div style=\"text-align:center;margin:0 0 22px;\">"
                + "<span style=\"display:inline-block;padding:14px 30px;font-size:30px;font-weight:700;letter-spacing:10px;color:#4361ee;background:#eef2ff;border:1px dashed #c7d2fe;border-radius:12px;\">" + code + "</span>"
                + "</div>"
                + "<p style=\"margin:0 0 18px;font-size:13px;color:#6b7280;line-height:1.7;\">验证码 <strong style=\"color:#ef4444;\">" + expireMinutes + " 分钟</strong>内有效，仅可使用一次。请勿将验证码转发或告知他人，工作人员不会向您索要验证码。</p>"
                + "<div style=\"border-top:1px solid #eef2f7;padding-top:16px;font-size:12px;color:#9ca3af;line-height:1.7;\">"
                + "如果这不是您本人的操作，请忽略本邮件，您的邮箱不会被注册。"
                + "</div>"
                + "</div>"
                + "</div>"
                + "<div style=\"max-width:520px;margin:14px auto 0;text-align:center;font-size:11px;color:#9ca3af;\">此邮件由系统自动发送，请勿直接回复</div>"
                + "</div>";
    }
}
