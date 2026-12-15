package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.entity.SecurityAuditLog;
import com.springboot.vaccineappointmentsystem.repository.SecurityAuditLogRepository;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 安全审计与风控统计服务。
 *
 * <p>记录认证、验证码投递、限流拦截、异常 IP 请求等统计数据；
 * 所有日志与接口输出均严格脱敏，绝不保存验证码明文、密码或密钥。</p>
 */
@Service
public class SecurityAuditService {

    private static final Logger log = LoggerFactory.getLogger(SecurityAuditService.class);

    public static final String EVENT_LOGIN_SUCCESS = "LOGIN_SUCCESS";
    public static final String EVENT_LOGIN_FAIL = "LOGIN_FAIL";
    public static final String EVENT_LOGIN_BLOCKED = "LOGIN_BLOCKED";
    public static final String EVENT_REGISTER_SUCCESS = "REGISTER_SUCCESS";
    public static final String EVENT_REGISTER_FAIL = "REGISTER_FAIL";
    public static final String EVENT_EMAIL_CODE_SENT = "EMAIL_CODE_SENT";
    public static final String EVENT_EMAIL_CODE_FAIL = "EMAIL_CODE_FAIL";
    public static final String EVENT_EMAIL_CODE_VERIFY_FAIL = "EMAIL_CODE_VERIFY_FAIL";
    public static final String EVENT_PASSWORD_RESET = "PASSWORD_RESET";
    public static final String EVENT_PASSWORD_CHANGE = "PASSWORD_CHANGE";
    public static final String EVENT_RATE_LIMITED = "RATE_LIMITED";
    public static final String EVENT_TURNSTILE_FAIL = "TURNSTILE_FAIL";
    public static final String EVENT_CIRCUIT_BREAKER = "CIRCUIT_BREAKER";

    private static final List<String> ANOMALOUS_EVENTS = List.of(
            EVENT_LOGIN_FAIL,
            EVENT_LOGIN_BLOCKED,
            EVENT_RATE_LIMITED,
            EVENT_TURNSTILE_FAIL,
            EVENT_EMAIL_CODE_VERIFY_FAIL
    );

    @Autowired(required = false)
    private SecurityAuditLogRepository auditLogRepository;

    @Autowired(required = false)
    private SysUserRepository sysUserRepository;

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    public void recordEvent(String eventType, String clientIp, String rawTarget,
                            Long userId, boolean success, String detail) {
        String masked = AccountIdentifierUtils.maskAccount(rawTarget);
        String safeIp = clientIp == null ? "unknown" : trimMax(clientIp, 64);
        String safeDetail = detail == null ? "" : trimMax(detail, 255);

        if (redisTemplate != null) {
            try {
                String dayKey = "stats:sec:" + LocalDate.now() + ":" + eventType;
                Long count = redisTemplate.opsForValue().increment(dayKey);
                if (count != null && count == 1) {
                    redisTemplate.expire(dayKey, Duration.ofDays(8));
                }
            } catch (Exception e) {
                log.debug("Redis 安全统计递增跳过: {}", e.getMessage());
            }
        }

        if (auditLogRepository != null) {
            try {
                SecurityAuditLog entry = new SecurityAuditLog();
                entry.setEventType(eventType);
                entry.setClientIp(safeIp);
                entry.setTargetMasked(masked);
                entry.setUserId(userId);
                entry.setSuccess(success);
                entry.setDetail(safeDetail);
                auditLogRepository.save(entry);
            } catch (Exception e) {
                log.warn("写入安全审计日志失败 eventType={} reason={}", eventType, e.getMessage());
            }
        }
    }

    /**
     * 汇总管理后台所需的用户认证与安全统计数据。
     */
    public Map<String, Object> getAdminSecuritySummary() {
        LocalDateTime startOfToday = LocalDate.now().atStartOfDay();
        Map<String, Object> result = new LinkedHashMap<>();

        if (sysUserRepository != null) {
            long totalUsers = sysUserRepository.countByRole("ROLE_USER");
            long verifiedUsers = sysUserRepository.countByRoleAndEmailVerified("ROLE_USER", 1);
            long unverifiedUsers = Math.max(0L, totalUsers - verifiedUsers);
            long todayNewUsers = sysUserRepository.countByRoleAndCreateTimeGreaterThanEqual("ROLE_USER", startOfToday);

            result.put("totalUsers", totalUsers);
            result.put("emailVerifiedUsers", verifiedUsers);
            result.put("unverifiedUsers", unverifiedUsers);
            result.put("todayNewUsers", todayNewUsers);
        }

        long emailSentSuccess = countEventToday(EVENT_EMAIL_CODE_SENT, startOfToday);
        long emailSentFail = countEventToday(EVENT_EMAIL_CODE_FAIL, startOfToday);
        long emailSentTotal = emailSentSuccess + emailSentFail;
        double emailSuccessRate = emailSentTotal > 0
                ? Math.round((double) emailSentSuccess / emailSentTotal * 10000.0) / 100.0
                : 100.0;

        long loginFailuresToday = countEventToday(EVENT_LOGIN_FAIL, startOfToday);
        long loginSuccessToday = countEventToday(EVENT_LOGIN_SUCCESS, startOfToday);
        long rateLimitedToday = countEventToday(EVENT_RATE_LIMITED, startOfToday)
                + countEventToday(EVENT_LOGIN_BLOCKED, startOfToday);
        long turnstileFailToday = countEventToday(EVENT_TURNSTILE_FAIL, startOfToday);

        result.put("dailyEmailCodeSends", emailSentTotal);
        result.put("dailyEmailCodeSuccess", emailSentSuccess);
        result.put("dailyEmailCodeFailure", emailSentFail);
        result.put("emailCodeSuccessRate", emailSuccessRate);
        result.put("dailyLoginFailures", loginFailuresToday);
        result.put("dailyLoginSuccess", loginSuccessToday);
        result.put("dailyRateLimitedRequests", rateLimitedToday);
        result.put("dailyTurnstileFailures", turnstileFailToday);

        List<Map<String, Object>> anomalousIps = new ArrayList<>();
        List<Map<String, Object>> emailFreqTop = new ArrayList<>();
        List<Map<String, Object>> recentEvents = new ArrayList<>();

        if (auditLogRepository != null) {
            List<Object[]> topIps = auditLogRepository.countTopAnomalousIps(
                    ANOMALOUS_EVENTS, startOfToday, PageRequest.of(0, 10));
            for (Object[] row : topIps) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("ip", row[0]);
                item.put("count", row[1]);
                anomalousIps.add(item);
            }

            List<Object[]> topEmails = auditLogRepository.countTopTargetByEvent(
                    EVENT_EMAIL_CODE_SENT, startOfToday, PageRequest.of(0, 10));
            for (Object[] row : topEmails) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("maskedEmail", row[0]);
                item.put("count", row[1]);
                emailFreqTop.add(item);
            }

            List<SecurityAuditLog> logs = auditLogRepository
                    .findByCreateTimeGreaterThanEqualOrderByCreateTimeDesc(startOfToday, PageRequest.of(0, 20));
            for (SecurityAuditLog l : logs) {
                Map<String, Object> ev = new LinkedHashMap<>();
                ev.put("eventType", l.getEventType());
                ev.put("clientIp", l.getClientIp());
                ev.put("targetMasked", l.getTargetMasked());
                ev.put("success", l.getSuccess());
                ev.put("detail", l.getDetail());
                ev.put("createTime", l.getCreateTime() != null ? l.getCreateTime().toString() : null);
                recentEvents.add(ev);
            }
        }

        result.put("anomalousIpRequestsCount", anomalousIps.stream()
                .mapToLong(m -> ((Number) m.get("count")).longValue()).sum());
        result.put("anomalousIpStats", anomalousIps);
        result.put("perEmailFrequency", emailFreqTop);
        result.put("recentSecurityEvents", recentEvents);
        return result;
    }

    private long countEventToday(String eventType, LocalDateTime startOfToday) {
        if (auditLogRepository != null) {
            try {
                return auditLogRepository.countByEventTypeAndCreateTimeGreaterThanEqual(eventType, startOfToday);
            } catch (Exception e) {
                log.debug("查询审计计数失败: {}", e.getMessage());
            }
        }
        if (redisTemplate != null) {
            try {
                String v = redisTemplate.opsForValue().get("stats:sec:" + LocalDate.now() + ":" + eventType);
                return v == null ? 0 : Long.parseLong(v);
            } catch (Exception ignored) {
            }
        }
        return 0L;
    }

    private static String trimMax(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }
}
