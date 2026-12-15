package com.springboot.vaccineappointmentsystem.service.mail;

import java.util.List;
import java.util.Map;

/**
 * 统一邮件发送服务提供商接口。
 *
 * <p>业务层（{@link com.springboot.vaccineappointmentsystem.service.MailService}）仅依赖此接口，
 * 通过配置 {@code app.mail.provider}（环境变量 {@code MAIL_PROVIDER}）在具体实现间切换：
 * <ul>
 *   <li>{@code tencent}：腾讯云邮件推送 SES API，默认方式（见 {@link TencentCloudEmailProvider}）</li>
 *   <li>{@code smtp}：标准 SMTP 邮件服务，备用方式（见 {@link SmtpEmailProvider}）</li>
 * </ul>
 * 后续如需接入其他邮件推送服务商，只需新增实现 {@link EmailProvider} 的 Spring Bean 并配置对应 {@code MAIL_PROVIDER}。</p>
 */
public interface EmailProvider {

    /** 提供商唯一标识（小写），例如 {@code "smtp"}、{@code "aliyun"}、{@code "tencent"}、{@code "ses"}、{@code "sendgrid"}。 */
    String getProviderType();

    /** 系统发件配置（凭据、发件人等）是否完整可用。 */
    boolean isConfigured();

    /**
     * 返回缺失或不合法的配置字段名称列表（绝不包含密钥或密码原文）。
     */
    default List<String> getMissingConfigFields() {
        return List.of();
    }

    /**
     * 返回脱敏后的配置完整性摘要（仅状态布尔值与非敏感发件元数据，绝不包含密钥、授权码或密码原文）。
     */
    default Map<String, Object> getSanitizedConfigSummary() {
        return Map.of(
                "provider", getProviderType(),
                "configured", isConfigured(),
                "missingFields", getMissingConfigFields()
        );
    }

    /**
     * 使用系统统一发件身份向动态收件人发送邮件。
     *
     * @param message 邮件内容（含动态收件人 {@link EmailMessage#to()}）
     * @throws MailDeliveryException 未配置、认证失败或投递失败时抛出
     */
    void send(EmailMessage message);
}
