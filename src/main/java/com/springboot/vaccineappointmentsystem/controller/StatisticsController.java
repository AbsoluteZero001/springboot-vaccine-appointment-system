package com.springboot.vaccineappointmentsystem.controller;

import com.springboot.vaccineappointmentsystem.dto.AppointmentStatistics;
import com.springboot.vaccineappointmentsystem.service.StatisticsService;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/statistics")
public class StatisticsController {

    @Autowired
    private StatisticsService statisticsService;

    @Autowired
    private SecurityAuditService securityAuditService;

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
        return ResponseEntity.ok(securityAuditService.getAdminSecuritySummary());
    }
}
