package com.springboot.vaccineappointmentsystem.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 分层安全防护与限流配置属性。
 */
@Data
@Component
@ConfigurationProperties(prefix = "security")
public class SecurityProperties {

    /** 可信反向代理 CIDR 列表，仅当直连 remoteAddr 匹配时才解析 X-Forwarded-For / X-Real-IP */
    private List<String> trustedProxies = new ArrayList<>(List.of(
            "127.0.0.1/32",
            "::1/128",
            "172.16.0.0/12"
    ));

    /** 非文件上传 JSON 请求体最大字节数（默认 64KB） */
    private int maxJsonBodyBytes = 65536;

    /** 请求 URL 最大长度 */
    private int maxUrlLength = 2048;

    private RateLimit rateLimit = new RateLimit();
    private Turnstile turnstile = new Turnstile();

    @Data
    public static class RateLimit {
        private boolean enabled = true;
        private int globalApiIpPerMinute = 120;
        private int loginIpFailuresPerMinute = 10;
        private long loginIpCooldownSeconds = 60;
        private int loginAccountIpFailuresMax = 5;
        private int loginAccountGlobalRiskThreshold = 15;
        private int registerIpPerHour = 5;
        private int registerDevicePerHour = 5;
        private int emailCodeIpPerMinute = 3;
        private int emailCodeIpPerHour = 10;
        private int verifyCodeIpMaxFailuresPerHour = 30;
        private int passwordResetIpPerHour = 10;
        private int passwordChangeUserPerHour = 10;
    }

    @Data
    public static class Turnstile {
        private boolean enabled = false;
        /** off / adaptive / always */
        private String mode = "adaptive";
        private String siteKey = "";
        private String secretKey = "";
        private String verifyUrl = "https://challenges.cloudflare.com/turnstile/v0/siteverify";
        private int timeoutSeconds = 5;
        private int riskEmailCodeIpThreshold = 2;
        private int riskRegisterIpThreshold = 2;
        private int riskLoginIpFailureThreshold = 3;
        private int riskLoginAccountFailureThreshold = 5;
    }
}
