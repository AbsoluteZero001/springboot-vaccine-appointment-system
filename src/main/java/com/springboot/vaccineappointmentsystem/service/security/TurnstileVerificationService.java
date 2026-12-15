package com.springboot.vaccineappointmentsystem.service.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Cloudflare Turnstile 服务端人机验证服务。
 *
 * <p>支持 off / adaptive（按风控阈值触发）/ always 模式；
 * 服务端调用 Cloudflare siteverify 接口完成校验，不信任前端单方面校验。</p>
 */
@Service
public class TurnstileVerificationService {

    private static final Logger log = LoggerFactory.getLogger(TurnstileVerificationService.class);

    private final SecurityProperties securityProperties;
    private final ObjectMapper objectMapper;
    private final RateLimitService rateLimitService;
    private final SecurityAuditService securityAuditService;
    private final SiteVerifyTransport transport;

    @Autowired
    public TurnstileVerificationService(SecurityProperties securityProperties,
                                        ObjectMapper objectMapper,
                                        RateLimitService rateLimitService,
                                        SecurityAuditService securityAuditService) {
        this(securityProperties, objectMapper, rateLimitService, securityAuditService, defaultTransport(securityProperties));
    }

    TurnstileVerificationService(SecurityProperties securityProperties,
                                 ObjectMapper objectMapper,
                                 RateLimitService rateLimitService,
                                 SecurityAuditService securityAuditService,
                                 SiteVerifyTransport transport) {
        this.securityProperties = securityProperties;
        this.objectMapper = objectMapper;
        this.rateLimitService = rateLimitService;
        this.securityAuditService = securityAuditService;
        this.transport = transport;
    }

    public boolean isConfiguredAndEnabled() {
        SecurityProperties.Turnstile cfg = securityProperties.getTurnstile();
        return cfg.isEnabled()
                && !"off".equalsIgnoreCase(cfg.getMode())
                && notBlank(cfg.getSiteKey())
                && notBlank(cfg.getSecretKey());
    }

    public String getMode() {
        if (!isConfiguredAndEnabled()) {
            return "off";
        }
        return "always".equalsIgnoreCase(securityProperties.getTurnstile().getMode()) ? "always" : "adaptive";
    }

    public String getSiteKey() {
        return isConfiguredAndEnabled() ? securityProperties.getTurnstile().getSiteKey() : "";
    }

    public boolean isRequiredForEmailCode(String clientIp, String purpose) {
        if (!isConfiguredAndEnabled()) {
            return false;
        }
        if ("always".equalsIgnoreCase(securityProperties.getTurnstile().getMode())) {
            return true;
        }
        if ("PASSWORD_RESET".equalsIgnoreCase(purpose)) {
            return true;
        }
        long count = rateLimitService.getCount("rl:mail:ip:h:" + clientIp);
        return count >= securityProperties.getTurnstile().getRiskEmailCodeIpThreshold();
    }

    public boolean isRequiredForRegister(String clientIp) {
        if (!isConfiguredAndEnabled()) {
            return false;
        }
        if ("always".equalsIgnoreCase(securityProperties.getTurnstile().getMode())) {
            return true;
        }
        long count = rateLimitService.getCount("rl:reg:ip:" + clientIp);
        return count >= securityProperties.getTurnstile().getRiskRegisterIpThreshold();
    }

    public boolean isRequiredForPasswordReset(String clientIp) {
        return isConfiguredAndEnabled();
    }

    public boolean isRequiredForLogin(String clientIp, String normalizedAccount) {
        if (!isConfiguredAndEnabled()) {
            return false;
        }
        if ("always".equalsIgnoreCase(securityProperties.getTurnstile().getMode())) {
            return true;
        }
        long ipFails = rateLimitService.getCount("rl:login:fail:ip10m:" + clientIp);
        if (ipFails >= securityProperties.getTurnstile().getRiskLoginIpFailureThreshold()) {
            return true;
        }
        if (notBlank(normalizedAccount)) {
            long accFails = rateLimitService.getCount("rl:login:fail:acc:" + normalizedAccount);
            return accFails >= securityProperties.getTurnstile().getRiskLoginAccountFailureThreshold();
        }
        return false;
    }

    public VerificationOutcome verify(String token, String clientIp) {
        if (!isConfiguredAndEnabled()) {
            return VerificationOutcome.passed();
        }
        if (!notBlank(token)) {
            return VerificationOutcome.missing("请先完成人机验证");
        }
        SecurityProperties.Turnstile cfg = securityProperties.getTurnstile();
        try {
            String formBody = "secret=" + urlEncode(cfg.getSecretKey().trim())
                    + "&response=" + urlEncode(token.trim())
                    + (notBlank(clientIp) ? "&remoteip=" + urlEncode(clientIp.trim()) : "");
            String responseJson = transport.postForm(cfg.getVerifyUrl(), formBody, Math.max(2, cfg.getTimeoutSeconds()));
            JsonNode root = objectMapper.readTree(responseJson);
            boolean success = root.path("success").asBoolean(false);
            if (success) {
                return VerificationOutcome.passed();
            }
            if (securityAuditService != null) {
                securityAuditService.recordEvent(
                        SecurityAuditService.EVENT_TURNSTILE_FAIL,
                        clientIp,
                        "turnstile",
                        null,
                        false,
                        "Turnstile verification rejected"
                );
            }
            return VerificationOutcome.failed("人机验证未通过，请刷新验证后重试");
        } catch (Exception e) {
            log.warn("Turnstile 服务端校验请求失败 ip={} reason={}", clientIp, e.getMessage());
            if (securityAuditService != null) {
                securityAuditService.recordEvent(
                        SecurityAuditService.EVENT_TURNSTILE_FAIL,
                        clientIp,
                        "turnstile",
                        null,
                        false,
                        "Turnstile verification error"
                );
            }
            return VerificationOutcome.failed("人机验证服务暂不可用，请稍后重试");
        }
    }

    private static SiteVerifyTransport defaultTransport(SecurityProperties props) {
        int timeoutSec = props != null && props.getTurnstile() != null
                ? Math.max(2, props.getTurnstile().getTimeoutSeconds())
                : 5;
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(timeoutSec))
                .build();
        return (url, formBody, timeout) -> {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(timeout))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Turnstile HTTP " + response.statusCode());
            }
            return response.body();
        };
    }

    private static String urlEncode(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }

    @FunctionalInterface
    interface SiteVerifyTransport {
        String postForm(String url, String formBody, int timeoutSeconds) throws Exception;
    }

    public record VerificationOutcome(boolean success, boolean missingToken, String message) {
        static VerificationOutcome passed() {
            return new VerificationOutcome(true, false, "ok");
        }

        static VerificationOutcome missing(String msg) {
            return new VerificationOutcome(false, true, msg);
        }

        static VerificationOutcome failed(String msg) {
            return new VerificationOutcome(false, false, msg);
        }
    }
}
