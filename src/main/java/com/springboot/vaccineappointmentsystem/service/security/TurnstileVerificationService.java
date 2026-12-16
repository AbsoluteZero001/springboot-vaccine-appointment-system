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

    public boolean isFallbackToLocalAllowed() {
        return securityProperties == null
                || securityProperties.getTurnstile() == null
                || securityProperties.getTurnstile().isFallbackToLocalCaptcha();
    }

    public boolean isRequiredForSensitiveAccountOp(String clientIp) {
        return isConfiguredAndEnabled();
    }

    public String preferredChallengeChannel(LocalCaptchaService localCaptchaService) {
        if (isConfiguredAndEnabled()) {
            return (localCaptchaService != null && localCaptchaService.isEnabled() && isFallbackToLocalAllowed())
                    ? "turnstile_or_local"
                    : "turnstile";
        }
        return (localCaptchaService != null && localCaptchaService.isEnabled()) ? "local" : "none";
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
        long count = rateLimitService.getSlidingWindowCount("rl:mail:sw:ip:h:" + clientIp, Duration.ofHours(1), false);
        return count >= securityProperties.getTurnstile().getRiskEmailCodeIpThreshold();
    }

    public boolean isRequiredForRegister(String clientIp) {
        if (!isConfiguredAndEnabled()) {
            return false;
        }
        if ("always".equalsIgnoreCase(securityProperties.getTurnstile().getMode())) {
            return true;
        }
        long count = rateLimitService.getSlidingWindowCount(
                "rl:reg:sw:ip:10m:" + clientIp, Duration.ofMinutes(10), false);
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
            return VerificationOutcome.serviceError("人机验证服务暂不可用，请稍后重试");
        }
    }

    /**
     * 双通道人机验证（Cloudflare Turnstile 优先 + 国内网络本地图形验证码安全兜底）。
     * 当 Turnstile 超时或不可用时绝不默认放行。
     */
    public DualChannelOutcome verifyChallenge(
            boolean required,
            String turnstileToken,
            String captchaId,
            String captchaCode,
            String clientIp,
            LocalCaptchaService localCaptchaService) {
        if (!required) {
            return DualChannelOutcome.passed("none");
        }
        boolean turnstileReady = isConfiguredAndEnabled();
        boolean localAllowed = localCaptchaService != null && localCaptchaService.isEnabled()
                && (!turnstileReady || isFallbackToLocalAllowed());

        if (turnstileReady && notBlank(turnstileToken)) {
            VerificationOutcome ts = verify(turnstileToken, clientIp);
            if (ts.success()) {
                return DualChannelOutcome.passed("turnstile");
            }
            if (ts.serviceError() && localAllowed) {
                if (notBlank(captchaId) && notBlank(captchaCode)
                        && localCaptchaService.verifyAndConsume(captchaId, captchaCode)) {
                    return DualChannelOutcome.passed("local");
                }
                return DualChannelOutcome.rejected(
                        "人机验证服务连接超时，请完成下方图形验证码后重试",
                        "local",
                        true
                );
            }
            if (!localAllowed || (!notBlank(captchaId) && !notBlank(captchaCode))) {
                return DualChannelOutcome.rejected(
                        ts.message(),
                        localAllowed ? "local" : "turnstile",
                        localAllowed
                );
            }
        }

        if (localAllowed) {
            if (!notBlank(captchaId) || !notBlank(captchaCode)) {
                return DualChannelOutcome.rejected(
                        turnstileReady ? "请先完成人机验证" : "请输入图形验证码",
                        preferredChallengeChannel(localCaptchaService),
                        true
                );
            }
            boolean ok = localCaptchaService.verifyAndConsume(captchaId, captchaCode);
            if (ok) {
                return DualChannelOutcome.passed("local");
            }
            return DualChannelOutcome.rejected("图形验证码错误或已过期，请刷新后重试", "local", true);
        }

        return DualChannelOutcome.rejected(
                turnstileReady ? "请先完成人机验证" : "人机验证服务暂不可用，请联系管理员",
                turnstileReady ? "turnstile" : "none",
                false
        );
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

    public record VerificationOutcome(boolean success, boolean missingToken, boolean serviceError, String message) {
        static VerificationOutcome passed() {
            return new VerificationOutcome(true, false, false, "ok");
        }

        static VerificationOutcome missing(String msg) {
            return new VerificationOutcome(false, true, false, msg);
        }

        static VerificationOutcome failed(String msg) {
            return new VerificationOutcome(false, false, false, msg);
        }

        static VerificationOutcome serviceError(String msg) {
            return new VerificationOutcome(false, false, true, msg);
        }
    }

    public record DualChannelOutcome(boolean success, String channel, boolean localCaptchaAvailable, String message) {
        static DualChannelOutcome passed(String channel) {
            return new DualChannelOutcome(true, channel, false, "ok");
        }

        static DualChannelOutcome rejected(String message, String channel, boolean localCaptchaAvailable) {
            return new DualChannelOutcome(false, channel, localCaptchaAvailable, message);
        }
    }
}
