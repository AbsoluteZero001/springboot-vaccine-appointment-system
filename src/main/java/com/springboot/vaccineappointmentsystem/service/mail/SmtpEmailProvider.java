package com.springboot.vaccineappointmentsystem.service.mail;

import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLHandshakeException;
import java.io.UnsupportedEncodingException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * 基于统一系统 SMTP 账号的邮件发送实现。
 *
 * <p>{@code MAIL_USERNAME} 与 {@code MAIL_PASSWORD} 仅用于系统发件身份认证，
 * 收件人地址由每次发送调用动态传入，支持任意合法目标邮箱。</p>
 */
@Component
public class SmtpEmailProvider implements EmailProvider {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailProvider.class);
    private static final String PROVIDER_TYPE = "smtp";
    private static final String FRIENDLY_UNAVAILABLE_MSG = "系统邮件服务暂不可用，请稍后再试或联系管理员";

    private final ObjectProvider<JavaMailSender> mailSenderProvider;

    @Value("${spring.mail.host:}")
    private String smtpHost;

    @Value("${spring.mail.username:}")
    private String smtpUsername;

    @Value("${spring.mail.password:}")
    private String smtpPassword;

    @Value("${spring.mail.properties.mail.smtp.auth:true}")
    private boolean smtpAuth = true;

    @Value("${app.mail.from:}")
    private String from;

    @Value("${app.mail.from-name:疫苗预约系统}")
    private String fromName;

    public SmtpEmailProvider(ObjectProvider<JavaMailSender> mailSenderProvider) {
        this.mailSenderProvider = mailSenderProvider;
    }

    @Override
    public String getProviderType() {
        return PROVIDER_TYPE;
    }

    @Override
    public boolean isConfigured() {
        if (mailSenderProvider.getIfAvailable() == null) {
            return false;
        }
        if (!notBlank(smtpHost) || !notBlank(resolveFromAddress())) {
            return false;
        }
        return !smtpAuth || (notBlank(smtpUsername) && notBlank(smtpPassword));
    }

    @Override
    public void send(EmailMessage message) {
        if (message == null || !notBlank(message.to())) {
            throw new MailDeliveryException(MailErrorType.INVALID_ADDRESS, "邮箱不能为空");
        }
        if (!isConfigured()) {
            log.warn("SMTP 发件服务配置不完整，无法发送邮件: missing={}", describeMissingConfig());
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        JavaMailSender mailSender = mailSenderProvider.getIfAvailable();
        if (mailSender == null) {
            log.warn("JavaMailSender Bean 未就绪，SMTP 发件服务不可用");
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        InternetAddress fromAddress = buildFromAddress();
        String recipient = message.to().trim();
        MimeMessage mimeMessage = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, "UTF-8");
            helper.setValidateAddresses(true);
            helper.setFrom(fromAddress);
            helper.setTo(recipient);
            helper.setSubject(message.subject());
            if (notBlank(message.htmlContent())) {
                helper.setText(message.plainText(), message.htmlContent());
            } else {
                helper.setText(message.plainText(), false);
            }
        } catch (AddressException e) {
            log.warn("收件邮箱地址格式无效 to={} reason={}", maskSafely(recipient), e.getMessage());
            throw new MailDeliveryException(MailErrorType.INVALID_ADDRESS, "邮箱格式不正确，请填写真实可收信的邮箱", e);
        } catch (MessagingException e) {
            log.warn("构建验证码邮件失败 to={} reason={}", maskSafely(recipient), e.getMessage());
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请确认邮箱地址正确或稍后重试", e);
        }

        try {
            mailSender.send(mimeMessage);
            log.info("验证码邮件已通过 SMTP 发送至 {}", maskSafely(recipient));
        } catch (MailAuthenticationException e) {
            log.error("SMTP 发件身份认证失败 host={} user={} reason={}",
                    smtpHost, maskSafely(smtpUsername), sanitizeLogMessage(e.getMessage()));
            throw new MailDeliveryException(MailErrorType.AUTH_FAILED,
                    "系统邮件服务认证异常，请稍后再试或联系管理员", e);
        } catch (MailException e) {
            throw classifyMailException(recipient, e);
        }
    }

    private InternetAddress buildFromAddress() {
        String address = resolveFromAddress();
        String displayName = notBlank(fromName) ? fromName.trim() : "疫苗预约系统";
        try {
            InternetAddress internetAddress = new InternetAddress(address, displayName, "UTF-8");
            internetAddress.validate();
            return internetAddress;
        } catch (AddressException | UnsupportedEncodingException e) {
            log.error("SMTP 发件人地址配置无效 from={}", maskSafely(address), e);
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG, e);
        }
    }

    private String resolveFromAddress() {
        if (notBlank(from)) {
            return from.trim();
        }
        return notBlank(smtpUsername) ? smtpUsername.trim() : "";
    }

    private MailDeliveryException classifyMailException(String recipient, MailException e) {
        List<Throwable> chain = collectCauses(e);
        String detail = sanitizeLogMessage(e.getMessage());

        for (Throwable t : chain) {
            if (t instanceof MailAuthenticationException
                    || t instanceof AuthenticationFailedException
                    || isSmtpAuthMessagingError(t)) {
                log.error("SMTP 发件身份认证失败 host={} user={} reason={}",
                        smtpHost, maskSafely(smtpUsername), detail);
                return new MailDeliveryException(MailErrorType.AUTH_FAILED,
                        "系统邮件服务认证异常，请稍后再试或联系管理员", e);
            }
        }

        for (Throwable t : chain) {
            if (t instanceof AddressException) {
                log.warn("SMTP 邮箱地址无效 to={} reason={}", maskSafely(recipient), detail);
                return new MailDeliveryException(MailErrorType.INVALID_ADDRESS,
                        "邮箱格式不正确，请填写真实可收信的邮箱", e);
            }
        }

        for (Throwable t : chain) {
            if (t instanceof ConnectException
                    || t instanceof SocketTimeoutException
                    || t instanceof UnknownHostException
                    || t instanceof SSLHandshakeException
                    || t.getClass().getSimpleName().contains("Connect")) {
                log.warn("SMTP 服务连接或超时失败 host={} to={} reason={}",
                        smtpHost, maskSafely(recipient), detail);
                return new MailDeliveryException(MailErrorType.SEND_FAILED,
                        "系统邮件服务连接超时，请稍后重试", e);
            }
        }

        log.warn("SMTP 邮件发送失败 host={} to={} reason={}",
                smtpHost, maskSafely(recipient), detail);
        return new MailDeliveryException(MailErrorType.SEND_FAILED,
                "验证码邮件发送失败，请确认邮箱地址正确或稍后重试", e);
    }

    private List<Throwable> collectCauses(Throwable root) {
        List<Throwable> result = new ArrayList<>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Queue<Throwable> queue = new ArrayDeque<>();
        queue.add(root);

        while (!queue.isEmpty()) {
            Throwable current = queue.poll();
            if (current == null || !visited.add(current)) {
                continue;
            }
            result.add(current);
            if (current.getCause() != null) {
                queue.add(current.getCause());
            }
            if (current instanceof MessagingException me && me.getNextException() != null) {
                queue.add(me.getNextException());
            }
            if (current instanceof MailSendException mse) {
                for (Exception nested : mse.getMessageExceptions()) {
                    queue.add(nested);
                }
                for (Exception nested : mse.getFailedMessages().values()) {
                    queue.add(nested);
                }
            }
        }
        return result;
    }

    private static boolean isSmtpAuthMessagingError(Throwable t) {
        if (!(t instanceof MessagingException) || t.getMessage() == null) {
            return false;
        }
        String msg = t.getMessage().toLowerCase();
        return msg.contains("535 ") || msg.contains("534 ") || msg.contains("authentication failed");
    }

    /** 返回缺失的 SMTP 配置字段名称（不含任何密码或授权码原文）。 */
    @Override
    public List<String> getMissingConfigFields() {
        List<String> missing = new ArrayList<>();
        if (mailSenderProvider.getIfAvailable() == null) {
            missing.add("JavaMailSender");
        }
        if (!notBlank(smtpHost)) {
            missing.add("spring.mail.host");
        }
        if (smtpAuth && !notBlank(smtpUsername)) {
            missing.add("spring.mail.username");
        }
        if (smtpAuth && !notBlank(smtpPassword)) {
            missing.add("spring.mail.password");
        }
        if (!notBlank(resolveFromAddress())) {
            missing.add("app.mail.from");
        }
        return List.copyOf(missing);
    }

    /** 返回脱敏后的 SMTP 配置摘要（绝不输出 MAIL_PASSWORD 原文）。 */
    @Override
    public Map<String, Object> getSanitizedConfigSummary() {
        List<String> missing = getMissingConfigFields();
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("provider", PROVIDER_TYPE);
        summary.put("configured", missing.isEmpty());
        summary.put("javaMailSenderReady", mailSenderProvider.getIfAvailable() != null);
        summary.put("hostConfigured", notBlank(smtpHost));
        summary.put("smtpAuth", smtpAuth);
        summary.put("usernameConfigured", notBlank(smtpUsername));
        summary.put("passwordConfigured", notBlank(smtpPassword));
        summary.put("fromConfigured", notBlank(resolveFromAddress()));
        summary.put("missingFields", missing);
        return Collections.unmodifiableMap(summary);
    }

    /** 仅用于服务端排查日志，绝不返回给前端，也不打印密码原文。 */
    private String describeMissingConfig() {
        List<String> missing = getMissingConfigFields();
        return missing.isEmpty() ? "unknown" : String.join(",", missing);
    }

    private String sanitizeLogMessage(String msg) {
        if (msg == null) {
            return "";
        }
        if (notBlank(smtpPassword)) {
            return msg.replace(smtpPassword, "***");
        }
        return msg;
    }

    private static String maskSafely(String email) {
        return notBlank(email) ? EmailVerificationService.maskEmail(email) : "<empty>";
    }

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }
}
