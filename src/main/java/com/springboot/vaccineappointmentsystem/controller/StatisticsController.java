package com.springboot.vaccineappointmentsystem.controller;

import com.springboot.vaccineappointmentsystem.dto.AppointmentStatistics;
import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.StatisticsService;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/statistics")
public class StatisticsController {

    @Autowired
    private StatisticsService statisticsService;

    @Autowired
    private SecurityAuditService securityAuditService;

    @Autowired(required = false)
    private MailService mailService;

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AppointmentStatistics> getStatistics() {
        return ResponseEntity.ok(statisticsService.getOverallStatistics());
    }

    /**
     * 管理后台用户认证与安全防护监控统计（不含验证码、密码或密钥等敏感信息）。
     */
    @GetMapping("/security")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> getSecurityStatistics() {
        Map<String, Object> summary = new LinkedHashMap<>(securityAuditService.getAdminSecuritySummary());
        if (mailService != null) {
            Map<String, Object> mailStatus = mailService.getConfigurationStatus();
            if (mailStatus != null && !mailStatus.isEmpty()) {
                summary.put("mailServiceConfigured", Boolean.TRUE.equals(mailStatus.get("configured")));
                summary.put("mailConfigStatus", mailStatus);
            } else {
                summary.put("mailServiceConfigured", mailService.isConfigured());
            }
        }
        return ResponseEntity.ok(summary);
    }

    /**
     * 管理后台邮件配置完整性自检状态（仅返回配置状态布尔值与非敏感元数据，绝不返回 SecretId/SecretKey 原文）。
     */
    @GetMapping("/mail-status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> getMailConfigurationStatus() {
        if (mailService == null) {
            return ResponseEntity.ok(Map.of(
                    "enabled", false,
                    "configured", false,
                    "missingFields", java.util.List.of("MailService")
            ));
        }
        return ResponseEntity.ok(mailService.getConfigurationStatus());
    }
}
