package com.springboot.vaccineappointmentsystem.service.mail;

/**
 * 邮件发送异常（配置缺失、发件认证失败、地址无效、投递失败或实际发信额度保护拦截）。
 *
 * <p>{@link #getMessage()} 仅包含可安全展示给前端用户的友好提示，
 * 绝不暴露 {@code MAIL_PASSWORD} 等内部环境变量或密钥。</p>
 */
public class MailDeliveryException extends RuntimeException {

    private final MailErrorType errorType;
    private final long retryAfterSeconds;

    public MailDeliveryException(MailErrorType errorType, String message) {
        this(errorType, message, 0L);
    }

    public MailDeliveryException(MailErrorType errorType, String message, long retryAfterSeconds) {
        super(message);
        this.errorType = errorType == null ? MailErrorType.SEND_FAILED : errorType;
        this.retryAfterSeconds = Math.max(0L, retryAfterSeconds);
    }

    public MailDeliveryException(MailErrorType errorType, String message, Throwable cause) {
        super(message, cause);
        this.errorType = errorType == null ? MailErrorType.SEND_FAILED : errorType;
        this.retryAfterSeconds = 0L;
    }

    public MailErrorType getErrorType() {
        return errorType;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
