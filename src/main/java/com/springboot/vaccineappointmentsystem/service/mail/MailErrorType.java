package com.springboot.vaccineappointmentsystem.service.mail;

/**
 * 邮件发送异常分类。
 *
 * <p>用于区分未配置、发件认证失败、地址无效以及网络/投递失败，
 * 同时避免向前端泄露内部配置项或凭据信息。</p>
 */
public enum MailErrorType {
    /** 邮件功能关闭或发件服务配置不完整 */
    NOT_CONFIGURED,
    /** 发件服务器身份认证失败（发件账号/授权码/API 凭据无效） */
    AUTH_FAILED,
    /** 收件或发件邮箱地址格式无效 */
    INVALID_ADDRESS,
    /** 网络连接超时、被拒或邮件服务器投递失败 */
    SEND_FAILED
}
