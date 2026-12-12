package com.springboot.vaccineappointmentsystem.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 邮箱验证码服务单元测试（不依赖 Spring 上下文与真实 SMTP）。
 */
class EmailVerificationServiceTest {

    private EmailVerificationService service;

    @BeforeEach
    void setUp() {
        service = new EmailVerificationService();
        ReflectionTestUtils.setField(service, "codeExpireSeconds", 600L);
        ReflectionTestUtils.setField(service, "resendIntervalSeconds", 60L);
        ReflectionTestUtils.setField(service, "maxSendsPerHour", 5);
        ReflectionTestUtils.setField(service, "maxSendsPerIpPerHour", 20);
    }

    @Test
    void rejectsInvalidEmailAddresses() {
        assertFalse(EmailVerificationService.isValidEmail("not-an-email"));
        assertFalse(EmailVerificationService.isValidEmail("user@"));
        assertFalse(EmailVerificationService.isValidEmail("@qq.com"));
        assertFalse(EmailVerificationService.isValidEmail("user@qq"));
        assertTrue(EmailVerificationService.isValidEmail("tangjinjie@ganlion.cc"));
        assertTrue(EmailVerificationService.isValidEmail("a.b+c@163.com"));
    }

    @Test
    void sendsSixDigitCodeAndConsumesItOnce() {
        EmailVerificationService.SendCodeResult result = service.createCode("User@Example.com", "10.0.0.1");
        assertTrue(result.success());
        assertEquals(6, result.code().length());
        assertTrue(result.code().matches("\\d{6}"));
        assertEquals(60, result.retryAfterSeconds());
        assertEquals(600, result.expireSeconds());

        assertTrue(service.verifyAndConsume("user@example.com", result.code()).success());
        // 一次性：同一验证码不能再次使用
        assertFalse(service.verifyAndConsume("user@example.com", result.code()).success());
    }

    @Test
    void enforcesResendCooldown() {
        assertTrue(service.createCode("user@example.com", "10.0.0.1").success());

        EmailVerificationService.SendCodeResult second = service.createCode("user@example.com", "10.0.0.1");
        assertFalse(second.success());
        assertTrue(second.retryAfterSeconds() > 0);
        assertTrue(second.message().contains("秒后再试"));
    }

    @Test
    void blocksAfterTooManyWrongAttempts() {
        String code = service.createCode("user@example.com", "10.0.0.1").code();
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 4; i++) {
            EmailVerificationService.VerifyResult result = service.verifyAndConsume("user@example.com", wrong);
            assertFalse(result.success());
        }
        EmailVerificationService.VerifyResult fifth = service.verifyAndConsume("user@example.com", wrong);
        assertFalse(fifth.success());
        assertTrue(fifth.message().contains("次数过多"));

        // 超过尝试上限后验证码已失效，正确验证码也不再可用
        assertFalse(service.verifyAndConsume("user@example.com", code).success());
    }

    @Test
    void discardReleasesCodeAndQuota() {
        assertTrue(service.createCode("user@example.com", "10.0.0.1").success());
        service.discard("user@example.com", "10.0.0.1");

        // 回滚后可立即重新发送，且不进入冷却
        EmailVerificationService.SendCodeResult retry = service.createCode("user@example.com", "10.0.0.1");
        assertTrue(retry.success());
    }

    @Test
    void capsSendsPerEmailPerHour() {
        for (int i = 0; i < 5; i++) {
            assertTrue(service.createCode("user@example.com", "10.0.0.1").success());
            service.discard("user@example.com", "10.0.0.1");
        }
        // discard 会退回配额，所以仍能发送；直接连续占用配额测试上限
        EmailVerificationService service2 = new EmailVerificationService();
        ReflectionTestUtils.setField(service2, "codeExpireSeconds", 600L);
        ReflectionTestUtils.setField(service2, "resendIntervalSeconds", 0L);
        ReflectionTestUtils.setField(service2, "maxSendsPerHour", 2);
        ReflectionTestUtils.setField(service2, "maxSendsPerIpPerHour", 100);

        assertTrue(service2.createCode("cap@example.com", "10.0.0.2").success());
        assertTrue(service2.createCode("cap@example.com", "10.0.0.2").success());
        EmailVerificationService.SendCodeResult third = service2.createCode("cap@example.com", "10.0.0.2");
        assertFalse(third.success());
        assertTrue(third.message().contains("发送次数过多"));
    }

    @Test
    void masksEmailForDisplay() {
        assertEquals("t***e@ganlion.cc", EmailVerificationService.maskEmail("tangjinjie@ganlion.cc"));
        assertEquals("a*@qq.com", EmailVerificationService.maskEmail("ab@qq.com"));
        assertEquals("*@qq.com", EmailVerificationService.maskEmail("a@qq.com"));
    }
}
