package com.springboot.vaccineappointmentsystem.service.mail;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class SmtpEmailProviderTest {

    private JavaMailSender mailSender;
    private SmtpEmailProvider provider;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage()).thenAnswer(inv -> new MimeMessage(Session.getInstance(new Properties())));
        provider = new SmtpEmailProvider(singleProvider(mailSender));
        ReflectionTestUtils.setField(provider, "smtpHost", "smtp.exmail.qq.com");
        ReflectionTestUtils.setField(provider, "smtpUsername", "system-sender@example.com");
        ReflectionTestUtils.setField(provider, "smtpPassword", "super-secret-smtp-auth");
        ReflectionTestUtils.setField(provider, "smtpAuth", true);
        ReflectionTestUtils.setField(provider, "from", "");
        ReflectionTestUtils.setField(provider, "fromName", "疫苗预约系统");
    }

    @Test
    void isConfiguredFallsBackToUsernameWhenFromIsBlank() {
        assertTrue(provider.isConfigured());
        assertEquals(List.of(), provider.getMissingConfigFields());
        Map<String, Object> okSummary = provider.getSanitizedConfigSummary();
        assertEquals(Boolean.TRUE, okSummary.get("configured"));
        assertEquals(Boolean.TRUE, okSummary.get("passwordConfigured"));
        assertFalse(okSummary.toString().contains("super-secret-smtp-auth"));

        ReflectionTestUtils.setField(provider, "smtpPassword", "");
        assertFalse(provider.isConfigured());
        assertEquals(List.of("spring.mail.password"), provider.getMissingConfigFields());
        assertEquals(Boolean.FALSE, provider.getSanitizedConfigSummary().get("passwordConfigured"));
    }

    @Test
    void throwsNotConfiguredWithoutLeakingInternalEnvNamesOrPassword() {
        ReflectionTestUtils.setField(provider, "smtpPassword", "");

        MailDeliveryException ex = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@qq.com", "subject", "123456", "<p>123456</p>")));

        assertEquals(MailErrorType.NOT_CONFIGURED, ex.getErrorType());
        assertFalse(ex.getMessage().contains("MAIL_PASSWORD"));
        assertFalse(ex.getMessage().contains("MAIL_USERNAME"));
        assertFalse(ex.getMessage().contains("授权码"));
        assertFalse(ex.getMessage().contains("super-secret"));
    }

    @Test
    void sendsToDynamicRecipientsUsingUnifiedSystemSender() throws Exception {
        for (String recipient : List.of(
                "10001@qq.com",
                "user@163.com",
                "user@126.com",
                "user@outlook.com",
                "user@hotmail.com",
                "user@gmail.com",
                "user@icloud.com",
                "hr@corp.com.cn"
        )) {
            MimeMessage sent = new MimeMessage(Session.getInstance(new Properties()));
            when(mailSender.createMimeMessage()).thenReturn(sent);

            provider.send(new EmailMessage(recipient, "验证码", "code", "<p>code</p>"));

            assertEquals(recipient, sent.getRecipients(Message.RecipientType.TO)[0].toString());
            assertTrue(sent.getFrom()[0].toString().contains("system-sender@example.com"));
        }
    }

    @Test
    void classifiesMailAuthenticationFailure() {
        doThrow(new MailAuthenticationException("535 Error: authentication failed"))
                .when(mailSender).send(any(MimeMessage.class));

        MailDeliveryException ex = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@gmail.com", "subject", "123456", null)));

        assertEquals(MailErrorType.AUTH_FAILED, ex.getErrorType());
        assertFalse(ex.getMessage().contains("super-secret-smtp-auth"));
        assertFalse(ex.getMessage().contains("MAIL_PASSWORD"));
    }

    @Test
    void classifiesNestedAuthenticationFailureInsideMailSendException() {
        MailSendException wrapped = new MailSendException("Mail server connection failed",
                null, Map.of("msg", new AuthenticationFailedException("535 login fail")));
        doThrow(wrapped).when(mailSender).send(any(MimeMessage.class));

        MailDeliveryException ex = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@outlook.com", "subject", "123456", null)));

        assertEquals(MailErrorType.AUTH_FAILED, ex.getErrorType());
    }

    @Test
    void classifiesTimeoutAndDeliveryFailuresSeparately() {
        doThrow(new MailSendException("Failed", new SocketTimeoutException("Read timed out")))
                .when(mailSender).send(any(MimeMessage.class));

        MailDeliveryException timeoutEx = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@163.com", "subject", "123456", null)));
        assertEquals(MailErrorType.SEND_FAILED, timeoutEx.getErrorType());
        assertTrue(timeoutEx.getMessage().contains("超时"));

        doThrow(new MailSendException("550 Mailbox unavailable"))
                .when(mailSender).send(any(MimeMessage.class));
        MailDeliveryException sendEx = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("bad@example.com", "subject", "123456", null)));
        assertEquals(MailErrorType.SEND_FAILED, sendEx.getErrorType());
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
