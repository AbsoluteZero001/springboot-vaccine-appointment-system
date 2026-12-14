package com.springboot.vaccineappointmentsystem.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.service.mail.EmailMessage;
import com.springboot.vaccineappointmentsystem.service.mail.EmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import com.springboot.vaccineappointmentsystem.service.mail.SmtpEmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.TencentEmailProvider;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class MailServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void switchesBetweenRealTencentAndSmtpProvidersViaConfiguration() throws Exception {
        // 1. 准备 TencentEmailProvider（Mock 底层 HttpClient）
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> okResponse = mock(HttpResponse.class);
        when(okResponse.statusCode()).thenReturn(200);
        when(okResponse.body()).thenReturn("""
                {"Response":{"MessageId":"tc-msg-1","RequestId":"tc-req-1"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(okResponse);

        TencentEmailProvider tencentProvider = new TencentEmailProvider(new ObjectMapper(), httpClient, null);
        ReflectionTestUtils.setField(tencentProvider, "apiKey", "AKIDdemo:SecretDemo");
        ReflectionTestUtils.setField(tencentProvider, "from", "noreply@mail.example.com");

        // 2. 准备 SmtpEmailProvider（Mock 底层 JavaMailSender）
        JavaMailSender mailSender = mock(JavaMailSender.class);
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        SmtpEmailProvider smtpProvider = new SmtpEmailProvider(singleProvider(mailSender));
        ReflectionTestUtils.setField(smtpProvider, "smtpHost", "smtp.exmail.qq.com");
        ReflectionTestUtils.setField(smtpProvider, "smtpUsername", "sender@example.com");
        ReflectionTestUtils.setField(smtpProvider, "smtpPassword", "smtp-auth-code");

        MailService mailService = new MailService(List.of(smtpProvider, tencentProvider));
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "defaultExpireSeconds", 600);

        // 切换至腾讯云推送
        ReflectionTestUtils.setField(mailService, "providerType", "tencent");
        assertTrue(mailService.isConfigured());
        mailService.sendVerificationCode("User@QQ.com", "654321");
        verify(httpClient, times(1)).send(any(HttpRequest.class), any());
        verify(mailSender, never()).send(any(MimeMessage.class));

        // 切换至备用 SMTP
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
