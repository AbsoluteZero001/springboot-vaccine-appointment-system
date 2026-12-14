package com.springboot.vaccineappointmentsystem.service.mail;

import java.util.Map;

/**
 * 邮件传输模型，屏蔽底层邮件服务商实现差异。
 *
 * @param to             动态收件人邮箱地址
 * @param subject        邮件主题
 * @param plainText      纯文本正文
 * @param htmlContent    HTML 正文（可为空）
 * @param templateParams 模板变量（供支持模板推送的云服务商使用，如 code、expireMinutes）
 */
public record EmailMessage(
        String to,
        String subject,
        String plainText,
        String htmlContent,
        Map<String, String> templateParams
) {
    public EmailMessage {
        templateParams = templateParams == null ? Map.of() : Map.copyOf(templateParams);
    }

    public EmailMessage(String to, String subject, String plainText, String htmlContent) {
        this(to, subject, plainText, htmlContent, Map.of());
    }
}
