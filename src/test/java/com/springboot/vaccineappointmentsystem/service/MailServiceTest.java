package com.springboot.vaccineappointmentsystem.service;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.service.mail.EmailMessage;
import com.springboot.vaccineappointmentsystem.service.mail.EmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.MailConfigurationDiagnostics;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import com.springboot.vaccineappointmentsystem.service.mail.SmtpEmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.tencentcloudapi.ses.v20201002.SesClient;
import com.tencentcloudapi.ses.v20201002.models.SendEmailRequest;
import com.tencentcloudapi.ses.v20201002.models.SendEmailResponse;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MailServiceTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void switchesBetweenTencentCloudSesAndSmtpProvidersViaConfiguration() throws Exception {
        // 1. 准备 TencentCloudEmailProvider（Mock 官方 SesClient，且不配置 MAIL_PASSWORD）
        SesClient sesClient = mock(SesClient.class);
        SendEmailResponse okResponse = new SendEmailResponse();
        okResponse.setMessageId("tc-msg-1");
        okResponse.setRequestId("tc-req-1");
        when(sesClient.SendEmail(any(SendEmailRequest.class))).thenReturn(okResponse);

        TencentCloudEmailProvider tencentProvider = createTencentProviderWithMockSdk(sesClient);
        ReflectionTestUtils.setField(tencentProvider, "secretId", "AKIDdemo");
        ReflectionTestUtils.setField(tencentProvider, "secretKey", "SecretDemo");
        ReflectionTestUtils.setField(tencentProvider, "region", "ap-guangzhou");
        ReflectionTestUtils.setField(tencentProvider, "endpoint", "ses.tencentcloudapi.com");
        ReflectionTestUtils.setField(tencentProvider, "from", "verify@notify.evezero.cn");
        ReflectionTestUtils.setField(tencentProvider, "fromName", "疫苗预约");
        ReflectionTestUtils.setField(tencentProvider, "templateId", 74833L);

        // 2. 准备 SmtpEmailProvider（Mock 底层 JavaMailSender；当启用 tencent 时，即便 SMTP 未配置密码也不受影响）
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        SmtpEmailProvider smtpProvider = new SmtpEmailProvider(singleProvider(mailSender));
        ReflectionTestUtils.setField(smtpProvider, "smtpHost", "smtp.exmail.qq.com");
        ReflectionTestUtils.setField(smtpProvider, "smtpUsername", "sender@example.com");
        ReflectionTestUtils.setField(smtpProvider, "smtpPassword", "");

        MailService mailService = new MailService(List.of(smtpProvider, tencentProvider));
        assertEquals("tencent", mailService.getActiveProviderType());
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "defaultExpireSeconds", 600);

        // 切换至腾讯云 SES（不依赖 MAIL_PASSWORD）
        ReflectionTestUtils.setField(mailService, "providerType", "tencent");
        assertTrue(mailService.isConfigured());
        mailService.sendVerificationCode("User@QQ.com", "654321");

        ArgumentCaptor<SendEmailRequest> reqCaptor = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(sesClient, times(1)).SendEmail(reqCaptor.capture());
        verify(mailSender, never()).send(any(MimeMessage.class));

        SendEmailRequest sent = reqCaptor.getValue();
        assertEquals("疫苗预约 <verify@notify.evezero.cn>", sent.getFromEmailAddress());
        assertArrayEquals(new String[]{"user@qq.com"}, sent.getDestination());
        assertEquals("疫苗预约系统注册验证码", sent.getSubject());
        assertEquals(1L, sent.getTriggerType());
        assertNull(sent.getSimple());
        assertEquals(74833L, sent.getTemplate().getTemplateID());
        JsonNode tplJson = OBJECT_MAPPER.readTree(sent.getTemplate().getTemplateData());
        assertEquals("654321", tplJson.path("code").asText());

        // 切换至备用 SMTP（配置 SMTP 密码后可用）
        ReflectionTestUtils.setField(smtpProvider, "smtpPassword", "smtp-auth-code");
        ReflectionTestUtils.setField(mailService, "providerType", "smtp");
        assertTrue(mailService.isConfigured());
        mailService.sendVerificationCode("user@gmail.com", "112233", 300);
        verify(mailSender, times(1)).send(mimeMessage);
        assertEquals("user@gmail.com", mimeMessage.getRecipients(Message.RecipientType.TO)[0].toString());
    }

    @Test
    void rejectsUnknownProviderOrDisabledMailAsNotConfigured() {
        MailService mailService = new MailService(List.of(fakeProvider("smtp", true, new AtomicReference<>())));
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "providerType", "unknown-provider");

        MailDeliveryException unknownEx = assertThrows(MailDeliveryException.class,
                () -> mailService.sendVerificationCode("user@outlook.com", "123456"));
        assertEquals(MailErrorType.NOT_CONFIGURED, unknownEx.getErrorType());

        ReflectionTestUtils.setField(mailService, "providerType", "smtp");
        ReflectionTestUtils.setField(mailService, "enabled", false);

        MailDeliveryException disabledEx = assertThrows(MailDeliveryException.class,
                () -> mailService.sendVerificationCode("user@163.com", "123456"));
        assertEquals(MailErrorType.NOT_CONFIGURED, disabledEx.getErrorType());
    }

    @Test
    void opensCircuitBreakerAfterRepeatedMailFailuresToProtectSesQuota() {
        EmailProvider failingProvider = new EmailProvider() {
            @Override
            public String getProviderType() {
                return "tencent";
            }

            @Override
            public boolean isConfigured() {
                return true;
            }

            @Override
            public void send(EmailMessage message) {
                throw new MailDeliveryException(MailErrorType.SEND_FAILED, "upstream error");
            }
        };

        MailService mailService = new MailService(List.of(failingProvider));
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "providerType", "tencent");
        ReflectionTestUtils.setField(mailService, "rateLimitService", new RateLimitService());
        ReflectionTestUtils.setField(mailService, "failClosedOnRedisError", false);
        ReflectionTestUtils.setField(mailService, "circuitBreakerFailureThreshold", 3);
        ReflectionTestUtils.setField(mailService, "circuitBreakerCooldownSeconds", 120L);

        for (int i = 0; i < 3; i++) {
            MailDeliveryException ex = assertThrows(MailDeliveryException.class,
                    () -> mailService.sendVerificationCode("cb@qq.com", "123456"));
            assertTrue(ex.getMessage().contains("upstream error"));
        }

        // 第 4 次触发熔断保护，直接拒绝而不再调用上游
        MailDeliveryException tripped = assertThrows(MailDeliveryException.class,
                () -> mailService.sendVerificationCode("cb@qq.com", "123456"));
        assertTrue(tripped.getMessage().contains("保护性限流"));
        assertEquals(Boolean.TRUE, mailService.getConfigurationStatus().get("circuitBreakerOpen"));
    }

    @Test
    void configurationStatusAndStartupDiagnosticsNeverExposeSecrets() throws Exception {
        TencentCloudEmailProvider tencentProvider = createTencentProviderWithMockSdk(mock(SesClient.class));
        ReflectionTestUtils.setField(tencentProvider, "secretId", "dummy-diag-id");
        ReflectionTestUtils.setField(tencentProvider, "secretKey", "dummy-diag-key");
        ReflectionTestUtils.setField(tencentProvider, "region", "ap-guangzhou");
        ReflectionTestUtils.setField(tencentProvider, "endpoint", "ses.tencentcloudapi.com");
        ReflectionTestUtils.setField(tencentProvider, "from", "verify@notify.evezero.cn");
        ReflectionTestUtils.setField(tencentProvider, "templateId", 74833L);

        MailService mailService = new MailService(List.of(tencentProvider));
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "providerType", "tencent");

        Map<String, Object> readyStatus = mailService.getConfigurationStatus();
        assertEquals(Boolean.TRUE, readyStatus.get("enabled"));
        assertEquals("tencent", readyStatus.get("activeProvider"));
        assertEquals(Boolean.TRUE, readyStatus.get("configured"));
        assertEquals(List.of(), readyStatus.get("missingFields"));
        String serializedReady = OBJECT_MAPPER.writeValueAsString(readyStatus);
        assertFalse(serializedReady.contains("dummy-diag-id"));
        assertFalse(serializedReady.contains("dummy-diag-key"));

        StandardEnvironment env = new StandardEnvironment();
        env.setActiveProfiles("prod");
        env.getPropertySources().addLast(new MapPropertySource("localDotEnvMail", Map.of()));
        MailConfigurationDiagnostics diagnostics = new MailConfigurationDiagnostics(mailService, env);

        Logger diagLogger = (Logger) LoggerFactory.getLogger(MailConfigurationDiagnostics.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        diagLogger.addAppender(appender);
        try {
            diagnostics.logConfigurationSummary();

            ReflectionTestUtils.setField(tencentProvider, "secretKey", "");
            Map<String, Object> incompleteStatus = mailService.getConfigurationStatus();
            assertEquals(Boolean.FALSE, incompleteStatus.get("configured"));
            assertEquals(List.of("secretKey"), incompleteStatus.get("missingFields"));
            diagnostics.logConfigurationSummary();

            assertEquals(2, appender.list.size());
            assertTrue(appender.list.get(0).getFormattedMessage().contains("邮件服务配置自检通过"));
            assertTrue(appender.list.get(1).getFormattedMessage().contains("邮件服务配置不完整"));
            assertTrue(appender.list.get(1).getFormattedMessage().contains("missing=secretKey"));
            for (ILoggingEvent ev : appender.list) {
                String msg = ev.getFormattedMessage();
                assertFalse(msg.contains("dummy-diag-id"));
                assertFalse(msg.contains("dummy-diag-key"));
            }
        } finally {
            diagLogger.detachAppender(appender);
        }
    }

    private static TencentCloudEmailProvider createTencentProviderWithMockSdk(SesClient sesClient) throws Exception {
        Class<?> factoryType = Class.forName(
                "com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider$SesClientFactory");
        Object factoryProxy = java.lang.reflect.Proxy.newProxyInstance(
                TencentCloudEmailProvider.class.getClassLoader(),
                new Class<?>[]{factoryType},
                (proxy, method, args) -> sesClient
        );
        Constructor<TencentCloudEmailProvider> ctor = TencentCloudEmailProvider.class
                .getDeclaredConstructor(ObjectMapper.class, factoryType);
        ctor.setAccessible(true);
        return ctor.newInstance(OBJECT_MAPPER, factoryProxy);
    }

    private static EmailProvider fakeProvider(String type, boolean configured, AtomicReference<EmailMessage> sink) {
        return new EmailProvider() {
            @Override
            public String getProviderType() {
                return type;
            }

            @Override
            public boolean isConfigured() {
                return configured;
            }

            @Override
            public void send(EmailMessage message) {
                sink.set(message);
            }
        };
    }

    private static ObjectProvider<JavaMailSender> singleProvider(JavaMailSender sender) {
        return new ObjectProvider<>() {
            @Override
            public JavaMailSender getObject(Object... args) {
                return sender;
            }

            @Override
            public JavaMailSender getIfAvailable() {
                return sender;
            }

            @Override
            public JavaMailSender getIfUnique() {
                return sender;
            }

            @Override
            public JavaMailSender getObject() {
                return sender;
            }
        };
    }
}
