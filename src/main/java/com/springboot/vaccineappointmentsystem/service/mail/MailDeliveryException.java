package com.springboot.vaccineappointmentsystem.service.mail;

/**
 * 邮件发送异常（配置缺失、发件认证失败、地址无效或投递失败）。
 *
 * <p>{@link #getMessage()} 仅包含可安全展示给前端用户的友好提示，
 * 绝不暴露 {@code MAIL_PASSWORD} 等内部环境变量或密钥。</p>
 */
public class MailDeliveryException extends RuntimeException {

    private final MailErrorType errorType;

    public MailDeliveryException(MailErrorType errorType, String message) {
        super(message);
        this.errorType = errorType == null ? MailErrorType.SEND_FAILED : errorType;
    }

    public MailDeliveryException(MailErrorType errorType, String message, Throwable cause) {
        super(message, cause);
        this.errorType = errorType == null ? MailErrorType.SEND_FAILED : errorType;
    }

    public MailErrorType getErrorType() {
        return errorType;
    }
}
