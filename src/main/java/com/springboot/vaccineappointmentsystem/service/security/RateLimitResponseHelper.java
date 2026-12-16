package com.springboot.vaccineappointmentsystem.service.security;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一限流（HTTP 429）与人机挑战（HTTP 403）响应构造器。
 *
 * <p>保留 {@code error} 字段兼容前端既有错误展示，同时返回结构化
 * {@code success / code / errorCode / message / retryAfter}，绝不泄露 Redis Key、明文邮箱或堆栈。</p>
 */
public final class RateLimitResponseHelper {

    public static final String ERROR_CODE_RATE_LIMITED = "RATE_LIMITED";
    public static final String DEFAULT_RATE_LIMIT_MESSAGE = "请求过于频繁，请稍后再试";

    private RateLimitResponseHelper() {
    }

    public static Map<String, Object> buildRateLimitedBody(String message, long retryAfterSeconds) {
        String safeMessage = (message == null || message.isBlank()) ? DEFAULT_RATE_LIMIT_MESSAGE : message;
        long effectiveRetry = Math.max(1L, retryAfterSeconds);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("code", 429);
        body.put("errorCode", ERROR_CODE_RATE_LIMITED);
        body.put("message", safeMessage);
        body.put("error", safeMessage);
        body.put("retryAfter", effectiveRetry);
        return body;
    }

    public static ResponseEntity<Map<String, Object>> tooManyRequests(String message, long retryAfterSeconds) {
        long effectiveRetry = Math.max(1L, retryAfterSeconds);
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(effectiveRetry))
                .body(buildRateLimitedBody(message, effectiveRetry));
    }

    public static ResponseEntity<Map<String, Object>> challengeRequired(
            String errorCode,
            String message,
            String captchaChannel,
            boolean localCaptchaAvailable,
            String turnstileSiteKey,
            int riskScore) {
        Map<String, Object> body = new HashMap<>();
        String safeMessage = (message == null || message.isBlank()) ? "请先完成人机验证" : message;
        body.put("success", false);
        body.put("code", 403);
        body.put("errorCode", errorCode == null ? "RISK_CHALLENGE_REQUIRED" : errorCode);
        body.put("message", safeMessage);
        body.put("error", safeMessage);
        body.put("captchaRequired", true);
        body.put("captchaChannel", captchaChannel == null ? "local" : captchaChannel);
        body.put("localCaptchaAvailable", localCaptchaAvailable);
        body.put("turnstileSiteKey", turnstileSiteKey == null ? "" : turnstileSiteKey);
        if (riskScore > 0) {
            body.put("riskScore", riskScore);
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }
}
