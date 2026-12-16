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
    private Captcha captcha = new Captcha();
    private RiskControl riskControl = new RiskControl();

    @Data
    public static class RateLimit {
        private boolean enabled = true;
        private int globalApiIpPerMinute = 120;
        private int loginIpRequestsPerMinute = 10;
        private int loginIpFailuresPerMinute = 10;
        private long loginIpCooldownSeconds = 60;
        private int loginAccountIpFailuresMax = 5;
        private int loginAccountGlobalRiskThreshold = 15;
        private int registerIpPer10Minutes = 5;
        private int registerIpPerHour = 10;
        private int registerDevicePerHour = 5;
        private int verifyCodeIpMaxFailuresPerHour = 30;
        private int passwordResetIpPer10Minutes = 3;
        private int passwordResetEmailPer10Minutes = 5;
        private int passwordResetIpPerHour = 10;
        private int passwordChangeUserPerHour = 10;
        private int emailBindUserPer10Minutes = 5;
        private int emailBindIpPer10Minutes = 10;
        private int phoneChangeUserPer10Minutes = 5;
        private int phoneChangeIpPer10Minutes = 10;
        private int captchaIpPerMinute = 30;
    }

    @Data
    public static class Turnstile {
        private boolean enabled = false;
        /** off / adaptive / always */
        private String mode = "adaptive";
        private boolean fallbackToLocalCaptcha = true;
        private String siteKey = "";
        private String secretKey = "";
        private String verifyUrl = "https://challenges.cloudflare.com/turnstile/v0/siteverify";
        private int timeoutSeconds = 5;
        private int riskEmailCodeIpThreshold = 2;
        private int riskRegisterIpThreshold = 2;
        private int riskLoginIpFailureThreshold = 3;
        private int riskLoginAccountFailureThreshold = 5;
    }

    @Data
    public static class Captcha {
        private boolean enabled = true;
        private long expireSeconds = 120;
        private int codeLength = 4;
        private boolean failClosedOnRedisError = true;
    }

    @Data
    public static class RiskControl {
        private boolean enabled = true;
        private int challengeThreshold = 40;
        private int blockThreshold = 80;
        private long blockCooldownSeconds = 120;
        private long natPassSeconds = 300;
        private int ipDistinctEmailsThreshold = 3;
        private int ipDistinctEmailsScore = 25;
        private int sendWithoutRegisterThreshold = 3;
        private int sendWithoutRegisterScore = 30;
        private int randomEmailPrefixScore = 20;
        private int registerFailThreshold = 3;
        private int highRegisterFailScore = 25;
        private int deviceEmailSwitchThreshold = 3;
        private int deviceEmailSwitchScore = 15;
        private int disposableEmailScore = 60;
        private int missingOrAnomalousUserAgentScore = 10;
        private boolean blockDisposableEmail = true;
        private List<String> disposableEmailDomains = new ArrayList<>(List.of(
                "mailinator.com",
                "guerrillamail.com",
                "guerrillamail.net",
                "guerrillamail.org",
                "10minutemail.com",
                "10minutemail.net",
                "tempmail.com",
                "tempmail.net",
                "temp-mail.org",
                "yopmail.com",
                "yopmail.fr",
                "yopmail.net",
                "throwawaymail.com",
                "sharklasers.com",
                "trashmail.com",
                "getnada.com",
                "mohmal.com",
                "dispostable.com",
                "maildrop.cc",
                "fakeinbox.com",
                "mintemail.com",
                "emailondeck.com",
                "mytemp.email",
                "burnermail.io"
        ));
    }
}
