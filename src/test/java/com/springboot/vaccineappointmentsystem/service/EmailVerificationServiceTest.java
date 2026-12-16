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
        ReflectionTestUtils.setField(service, "failClosedOnRedisError", false);
    }

    @Test
    void rejectsInvalidEmailAddresses() {
        assertFalse(EmailVerificationService.isValidEmail("not-an-email"));
        assertFalse(EmailVerificationService.isValidEmail("user@"));
        assertFalse(EmailVerificationService.isValidEmail("@qq.com"));
        assertFalse(EmailVerificationService.isValidEmail("user@qq"));
        assertFalse(EmailVerificationService.isValidEmail("user@123.456"));
        assertFalse(EmailVerificationService.isValidEmail("user@-bad.com"));
        assertFalse(EmailVerificationService.isValidEmail("user@bad..com"));
    }

    @Test
    void acceptsAllMajorEmailProvidersAndCorporateDomains() {
        assertTrue(EmailVerificationService.isValidEmail("123456@qq.com"));
        assertTrue(EmailVerificationService.isValidEmail("user@foxmail.com"));
        assertTrue(EmailVerificationService.isValidEmail("a.b+c@163.com"));
        assertTrue(EmailVerificationService.isValidEmail("user@126.com"));
        assertTrue(EmailVerificationService.isValidEmail("user@outlook.com"));
        assertTrue(EmailVerificationService.isValidEmail("user@hotmail.com"));
        assertTrue(EmailVerificationService.isValidEmail("user.name+vaccine@gmail.com"));
        assertTrue(EmailVerificationService.isValidEmail("user@icloud.com"));
        assertTrue(EmailVerificationService.isValidEmail("tangjinjie@ganlion.cc"));
        assertTrue(EmailVerificationService.isValidEmail("hr@corp-health.com.cn"));
        assertTrue(EmailVerificationService.isValidEmail("user@mail.xn--fiqs8s"));
    }

    @Test
    void rejectsExpiredCode() {
        EmailVerificationService shortLived = new EmailVerificationService();
        ReflectionTestUtils.setField(shortLived, "codeExpireSeconds", 0L);
        ReflectionTestUtils.setField(shortLived, "resendIntervalSeconds", 0L);
        ReflectionTestUtils.setField(shortLived, "maxSendsPerHour", 5);
        ReflectionTestUtils.setField(shortLived, "maxSendsPerIpPerHour", 20);
        ReflectionTestUtils.setField(shortLived, "failClosedOnRedisError", false);

        String code = shortLived.createCode("expire@qq.com", "10.0.0.1").code();
        EmailVerificationService.VerifyResult result = shortLived.verifyAndConsume("expire@qq.com", code);
        assertFalse(result.success());
        assertTrue(result.message().contains("过期"));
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
    void invalidateCodeDeletesCodeWithoutRefundingQuotaOrCooldown() {
        EmailVerificationService.SendCodeResult first = service.createCode("user@example.com", "10.0.0.1");
        assertTrue(first.success());
        service.invalidateCode(EmailVerificationService.VerificationPurpose.REGISTER, "user@example.com");

        // 作废后旧验证码不可再校验通过
        assertFalse(service.verifyAndConsume("user@example.com", first.code()).success());

        // 冷却与限流配额绝不退回，禁止通过作废/失败无限重试
        EmailVerificationService.SendCodeResult retry = service.createCode("user@example.com", "10.0.0.1");
        assertFalse(retry.success());
        assertTrue(retry.retryAfterSeconds() > 0);
    }

    @Test
    void capsSendsPerEmailPerHourWithoutQuotaRefundOnDiscard() {
        EmailVerificationService service2 = new EmailVerificationService();
        ReflectionTestUtils.setField(service2, "codeExpireSeconds", 600L);
        ReflectionTestUtils.setField(service2, "resendIntervalSeconds", 0L);
        ReflectionTestUtils.setField(service2, "maxSendsPerHour", 2);
        ReflectionTestUtils.setField(service2, "maxSendsPerIpPerHour", 100);
        ReflectionTestUtils.setField(service2, "failClosedOnRedisError", false);

        assertTrue(service2.createCode("cap@example.com", "10.0.0.2").success());
        // 即使调用兼容 discard()，配额也不会被退回
        service2.discard("cap@example.com", "10.0.0.2");
        assertTrue(service2.createCode("cap@example.com", "10.0.0.2").success());
        EmailVerificationService.SendCodeResult third = service2.createCode("cap@example.com", "10.0.0.2");
        assertFalse(third.success());
        assertTrue(third.message().contains("发送次数过多"));
    }

    @Test
    void capsSendsPerIpPerHour() {
        EmailVerificationService ipLimited = new EmailVerificationService();
        ReflectionTestUtils.setField(ipLimited, "codeExpireSeconds", 600L);
        ReflectionTestUtils.setField(ipLimited, "resendIntervalSeconds", 0L);
        ReflectionTestUtils.setField(ipLimited, "maxSendsPerHour", 10);
        ReflectionTestUtils.setField(ipLimited, "maxSendsPerIpPerHour", 2);
        ReflectionTestUtils.setField(ipLimited, "failClosedOnRedisError", false);

        assertTrue(ipLimited.createCode("a@qq.com", "192.168.1.50").success());
        assertTrue(ipLimited.createCode("b@163.com", "192.168.1.50").success());
        EmailVerificationService.SendCodeResult third = ipLimited.createCode("c@gmail.com", "192.168.1.50");
        assertFalse(third.success());
        assertTrue(third.message().contains("过于频繁"));
    }

    @Test
    void masksEmailForDisplay() {
        assertEquals("t***e@ganlion.cc", EmailVerificationService.maskEmail("tangjinjie@ganlion.cc"));
        assertEquals("a*@qq.com", EmailVerificationService.maskEmail("ab@qq.com"));
        assertEquals("*@qq.com", EmailVerificationService.maskEmail("a@qq.com"));
    }

    @Test
    void isolatesPurposesAndDoesNotStorePlaintextCode() {
        ReflectionTestUtils.setField(service, "resendIntervalSeconds", 0L);
        ReflectionTestUtils.setField(service, "maxSendsPerDay", 20);
        ReflectionTestUtils.setField(service, "maxSendsPerIpPerMinute", 20);
        ReflectionTestUtils.setField(service, "maxSendsPerDevicePerHour", 20);
        ReflectionTestUtils.setField(service, "globalMaxSendsPerMinute", 100);
        ReflectionTestUtils.setField(service, "globalMaxSendsPerDay", 500);

        EmailVerificationService.SendCodeResult reg = service.createCode(
                EmailVerificationService.VerificationPurpose.REGISTER, "iso@qq.com", "10.0.0.9", "dev-1");
        assertTrue(reg.success());

        // 内部存储中绝不保存明文验证码
        @SuppressWarnings("unchecked")
        var storedMap = (java.util.Map<String, Object>) ReflectionTestUtils.getField(service, "localCodes");
        assertNotNull(storedMap);
        String entryStr = storedMap.values().iterator().next().toString();
        assertFalse(entryStr.contains(reg.code()), "不得以明文存储验证码");

        // 注册验证码不得用于重置密码
        assertFalse(service.verifyAndConsume(
                EmailVerificationService.VerificationPurpose.PASSWORD_RESET, "iso@qq.com", reg.code(), "10.0.0.9").success());

        // 重发会覆盖旧验证码，使旧验证码失效
        EmailVerificationService.SendCodeResult reg2 = service.createCode(
                EmailVerificationService.VerificationPurpose.REGISTER, "iso@qq.com", "10.0.0.9", "dev-1");
        assertTrue(reg2.success());
        if (!reg.code().equals(reg2.code())) {
            assertFalse(service.verifyAndConsume(
                    EmailVerificationService.VerificationPurpose.REGISTER, "iso@qq.com", reg.code(), "10.0.0.9").success());
        }
        assertTrue(service.verifyAndConsume(
                EmailVerificationService.VerificationPurpose.REGISTER, "iso@qq.com", reg2.code(), "10.0.0.9").success());
    }
}
