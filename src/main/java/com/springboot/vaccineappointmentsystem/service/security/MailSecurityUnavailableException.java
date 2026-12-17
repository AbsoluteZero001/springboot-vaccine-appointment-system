package com.springboot.vaccineappointmentsystem.service.security;

/**
 * 邮件安全存储（Redis）不可用异常。
 *
 * <p>当开启 {@code app.mail.fail-closed-on-redis-error=true} 且 Redis 发生连接或执行故障时抛出，
 * 阻断验证码生成、校验与邮件发送，防止降级为单机内存计数导致防刷失效。</p>
 */
public class MailSecurityUnavailableException extends RuntimeException {

    public MailSecurityUnavailableException(String message) {
        super(message);
    }

    public MailSecurityUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
