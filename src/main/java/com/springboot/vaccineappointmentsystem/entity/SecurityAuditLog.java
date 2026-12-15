package com.springboot.vaccineappointmentsystem.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 安全与邮件审计日志实体。
 *
 * <p>严格脱敏记录认证、限流、防刷、邮件推送等事件，
 * 严禁写入密码、验证码明文、SecretKey 或完整凭证。</p>
 */
@Entity
@Table(name = "security_audit_log", indexes = {
        @Index(name = "idx_sal_type_time", columnList = "eventType, createTime"),
        @Index(name = "idx_sal_ip_time", columnList = "clientIp, createTime"),
        @Index(name = "idx_sal_create_time", columnList = "createTime")
})
@Data
public class SecurityAuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String eventType;

    @Column(length = 64)
    private String clientIp;

    @Column(length = 120)
    private String targetMasked;

    @Column
    private Long userId;

    @Column(nullable = false)
    private Boolean success = Boolean.FALSE;

    @Column(length = 255)
    private String detail;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createTime;
}
