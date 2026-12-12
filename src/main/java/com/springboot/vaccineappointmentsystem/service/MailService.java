package com.springboot.vaccineappointmentsystem.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.io.UnsupportedEncodingException;

/**
 * 邮件发送服务（注册邮箱验证码）。
 *
 * <p>SMTP 账号通过环境变量注入，未配置账号密码时 {@link #isConfigured()} 返回 false，
 * 接口会给出明确提示而不是静默失败。</p>
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    private final JavaMailSender mailSender;

    @Value("${app.mail.enabled:true}")
    private boolean enabled;

    @Value("${app.mail.from:}")
    private String from;

    @Value("${app.mail.from-name:疫苗预约系统}")
    private String fromName;

    @Value("${spring.mail.username:}")
    private String smtpUsername;

    @Value("${spring.mail.password:}")
    private String smtpPassword;

    public MailService(JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    /** SMTP 账号是否已配置完整。 */
    public boolean isConfigured() {
        return enabled && notBlank(from) && notBlank(smtpUsername) && notBlank(smtpPassword);
    }

    /**
     * 发送验证码邮件。
     *
     * @param toEmail       收件邮箱
     * @param code          6 位验证码
     * @param expireSeconds 有效期（秒）
     * @throws MailDeliveryException 未配置 SMTP 或发送失败
     */
    public void sendVerificationCode(String toEmail, String code, int expireSeconds) {
        if (!isConfigured()) {
            throw new MailDeliveryException(buildConfigurationHint());
        }

        int expireMinutes = Math.max(1, expireSeconds / 60);
        MimeMessage message = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(buildFromAddress());
            helper.setTo(toEmail);
            helper.setSubject("【疫苗预约系统】邮箱验证码 " + code);
            helper.setText(buildPlainText(code, expireMinutes), buildHtml(code, expireMinutes));
            mailSender.send(message);
            log.info("验证码邮件已发送至 {}", EmailVerificationService.maskEmail(toEmail));
        } catch (MessagingException | UnsupportedEncodingException | MailException e) {
            log.warn("验证码邮件发送失败 to={} reason={}", EmailVerificationService.maskEmail(toEmail), e.getMessage());
            throw new MailDeliveryException("验证码邮件发送失败，请确认邮箱地址正确或稍后重试");
        }
    }

    private InternetAddress buildFromAddress() throws UnsupportedEncodingException {
        String address = notBlank(from) ? from : smtpUsername;
        return new InternetAddress(address, fromName, "UTF-8");
    }

    /** 明确告诉使用者缺哪一项配置，避免“未配置”这类无法定位的提示。 */
    private String buildConfigurationHint() {
        if (!enabled) {
            return "邮件功能已关闭（MAIL_ENABLED=false），注册验证码无法发送";
        }
        if (!notBlank(from)) {
            return "未配置发件人地址，请设置 MAIL_FROM 或 MAIL_USERNAME";
        }
        if (!notBlank(smtpUsername)) {
            return "未配置发件邮箱账号，请设置 MAIL_USERNAME";
        }
        if (!notBlank(smtpPassword)) {
            return "未配置邮箱授权码（MAIL_PASSWORD），请填写邮箱后台生成的客户端专用密码";
        }
        return "邮件服务配置不完整，请检查 SMTP 账号与授权码";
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

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    /** 邮件发送异常（配置缺失或投递失败），消息可直接展示给用户。 */
    public static class MailDeliveryException extends RuntimeException {
        public MailDeliveryException(String message) {
            super(message);
        }
    }
}
