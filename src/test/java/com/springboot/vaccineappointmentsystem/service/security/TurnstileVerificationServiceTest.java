package com.springboot.vaccineappointmentsystem.service.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class TurnstileVerificationServiceTest {

    @Test
    void verifiesTokenViaServerSideSiteverifyAndFailsClosedOnInvalid() {
        SecurityProperties props = new SecurityProperties();
        props.getTurnstile().setEnabled(true);
        props.getTurnstile().setMode("adaptive");
        props.getTurnstile().setSiteKey("0x4AAAA-site");
        props.getTurnstile().setSecretKey("0x4AAAA-secret");

        RateLimitService limiter = new RateLimitService();
        TurnstileVerificationService service = new TurnstileVerificationService(
                props,
                new ObjectMapper(),
                limiter,
                null,
                (url, body, timeout) -> body.contains("response=valid-token")
                        ? "{\"success\":true}"
                        : "{\"success\":false,\"error-codes\":[\"invalid-input-response\"]}"
        );

        assertTrue(service.isConfiguredAndEnabled());
        assertFalse(service.isRequiredForRegister("198.51.100.5"));

        // 触发风控阈值后要求人机验证
        limiter.increment("rl:reg:ip:198.51.100.5", Duration.ofHours(1));
        limiter.increment("rl:reg:ip:198.51.100.5", Duration.ofHours(1));
        assertTrue(service.isRequiredForRegister("198.51.100.5"));

        assertFalse(service.verify("", "198.51.100.5").success());
        assertFalse(service.verify("bad-token", "198.51.100.5").success());
        assertTrue(service.verify("valid-token", "198.51.100.5").success());
    }
}
