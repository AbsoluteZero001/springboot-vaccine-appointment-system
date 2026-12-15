package com.springboot.vaccineappointmentsystem.service.mail;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.ses.v20201002.SesClient;
import com.tencentcloudapi.ses.v20201002.models.SendEmailRequest;
import com.tencentcloudapi.ses.v20201002.models.SendEmailResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TencentCloudEmailProviderTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    // 纯占位测试常量，不具备任何真实凭证能力；保留用于验证传递与日志脱敏行为
    private static final String TEST_SECRET_ID = "dummy-ses-id-00000000";
    private static final String TEST_SECRET_KEY = "dummy-ses-key-0000000";

    private SesClient sesClient;
    private AtomicReference<ClientParams> capturedClientParams;
    private TencentCloudEmailProvider provider;

    @BeforeEach
    void setUp() {
        sesClient = mock(SesClient.class);
        capturedClientParams = new AtomicReference<>();
        provider = new TencentCloudEmailProvider(OBJECT_MAPPER, (id, key, region, endpoint, timeoutSec) -> {
            capturedClientParams.set(new ClientParams(id, key, region, endpoint, timeoutSec));
            return sesClient;
        });
        ReflectionTestUtils.setField(provider, "secretId", TEST_SECRET_ID);
        ReflectionTestUtils.setField(provider, "secretKey", TEST_SECRET_KEY);
        ReflectionTestUtils.setField(provider, "region", "ap-guangzhou");
        ReflectionTestUtils.setField(provider, "endpoint", "ses.tencentcloudapi.com");
        ReflectionTestUtils.setField(provider, "from", "verify@notify.evezero.cn");
        ReflectionTestUtils.setField(provider, "fromName", "疫苗预约");
        ReflectionTestUtils.setField(provider, "templateId", 74833L);
        ReflectionTestUtils.setField(provider, "defaultSubject", "疫苗预约系统注册验证码");
        ReflectionTestUtils.setField(provider, "timeoutSeconds", 10);
    }

    @Test
    void sendsTemplateEmailToDynamicRecipientsWithoutSimplePayloadOrSecretLeak() throws Exception {
        SendEmailResponse okResp = new SendEmailResponse();
        okResp.setMessageId("msg-ses-001");
        okResp.setRequestId("req-ses-001");
        when(sesClient.SendEmail(any(SendEmailRequest.class))).thenReturn(okResp);

        Logger providerLogger = (Logger) LoggerFactory.getLogger(TencentCloudEmailProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        providerLogger.addAppender(appender);

        try {
            List<String> recipients = List.of(
                    "123456@qq.com",
                    "user@163.com",
                    "user@126.com",
                    "user@outlook.com",
                    "user@gmail.com",
                    "user@icloud.com",
                    "staff@corp.com.cn"
            );

            for (String recipient : recipients) {
                provider.send(new EmailMessage(
                        recipient,
                        "疫苗预约系统注册验证码",
                        "ignored plain text",
                        "<p>ignored html</p>",
                        Map.of("code", "123456")
                ));
            }

            assertNotNull(capturedClientParams.get());
            assertEquals(TEST_SECRET_ID, capturedClientParams.get().secretId());
            assertEquals(TEST_SECRET_KEY, capturedClientParams.get().secretKey());
            assertEquals("ap-guangzhou", capturedClientParams.get().region());
            assertEquals("ses.tencentcloudapi.com", capturedClientParams.get().endpoint());
            assertEquals(10, capturedClientParams.get().timeoutSeconds());

            ArgumentCaptor<SendEmailRequest> reqCaptor = ArgumentCaptor.forClass(SendEmailRequest.class);
            verify(sesClient, times(recipients.size())).SendEmail(reqCaptor.capture());

            List<SendEmailRequest> requests = reqCaptor.getAllValues();
            for (int i = 0; i < recipients.size(); i++) {
                SendEmailRequest req = requests.get(i);
                assertEquals("疫苗预约 <verify@notify.evezero.cn>", req.getFromEmailAddress());
                assertArrayEquals(new String[]{recipients.get(i)}, req.getDestination());
                assertEquals(1, req.getDestination().length);
                assertEquals("疫苗预约系统注册验证码", req.getSubject());
                assertEquals(1L, req.getTriggerType());
                assertNull(req.getSimple(), "不得使用已废弃的 Simple 参数");
                assertNotNull(req.getTemplate());
                assertEquals(74833L, req.getTemplate().getTemplateID());

                JsonNode templateData = OBJECT_MAPPER.readTree(req.getTemplate().getTemplateData());
                assertEquals(1, templateData.size());
                assertEquals("123456", templateData.path("code").asText());
            }

            // 日志不得包含 SecretKey、SecretId 或验证码明文
            for (ILoggingEvent event : appender.list) {
                String msg = event.getFormattedMessage();
                assertFalse(msg.contains(TEST_SECRET_KEY), "日志不得包含 SecretKey");
                assertFalse(msg.contains(TEST_SECRET_ID), "日志不得包含 SecretId");
                assertFalse(msg.contains("123456"), "日志不得包含验证码明文");
                assertTrue(msg.contains("msg-ses-001"));
                assertTrue(msg.contains("req-ses-001"));
            }
        } finally {
            providerLogger.detachAppender(appender);
        }
    }

    @Test
    void rejectsMissingApiKeysOrMissingTemplateOrInvalidRecipient() {
        ReflectionTestUtils.setField(provider, "secretId", "");
        assertFalse(provider.isConfigured());

        MailDeliveryException missingId = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@qq.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "123456"))));
        assertEquals(MailErrorType.NOT_CONFIGURED, missingId.getErrorType());
        assertFalse(missingId.getMessage().contains("TENCENT_SES"));
        assertFalse(missingId.getMessage().contains(TEST_SECRET_KEY));
        verifyNoInteractions(sesClient);

        ReflectionTestUtils.setField(provider, "secretId", TEST_SECRET_ID);
        ReflectionTestUtils.setField(provider, "secretKey", "  ");
        assertFalse(provider.isConfigured());
        MailDeliveryException missingKey = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@qq.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "123456"))));
        assertEquals(MailErrorType.NOT_CONFIGURED, missingKey.getErrorType());

        ReflectionTestUtils.setField(provider, "secretKey", TEST_SECRET_KEY);
        ReflectionTestUtils.setField(provider, "templateId", 0L);
        assertFalse(provider.isConfigured());
        MailDeliveryException missingTemplate = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@qq.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "123456"))));
        assertEquals(MailErrorType.NOT_CONFIGURED, missingTemplate.getErrorType());

        ReflectionTestUtils.setField(provider, "templateId", 74833L);
        MailDeliveryException invalidEmail = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("not-an-email", "疫苗预约系统注册验证码", "", null, Map.of("code", "123456"))));
        assertEquals(MailErrorType.INVALID_ADDRESS, invalidEmail.getErrorType());
        verifyNoInteractions(sesClient);
    }

    @Test
    void classifiesAuthFailureRateLimitTimeoutAndDeliveryFailuresSafely() throws Exception {
        // 1. API 认证失败（含故意混入的 SecretKey，确保日志与异常都脱敏）
        when(sesClient.SendEmail(any(SendEmailRequest.class)))
                .thenThrow(new TencentCloudSDKException(
                        "Signature invalid for " + TEST_SECRET_KEY,
                        "req-auth-01",
                        "AuthFailure.SignatureFailure"
                ));

        Logger providerLogger = (Logger) LoggerFactory.getLogger(TencentCloudEmailProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        providerLogger.addAppender(appender);

        try {
            MailDeliveryException authEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@gmail.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.AUTH_FAILED, authEx.getErrorType());
            assertFalse(authEx.getMessage().contains(TEST_SECRET_KEY));
            assertFalse(authEx.getMessage().contains(TEST_SECRET_ID));

            // 2. API 限流
            when(sesClient.SendEmail(any(SendEmailRequest.class)))
                    .thenThrow(new TencentCloudSDKException(
                            "Too many requests",
                            "req-rate-01",
                            "RequestLimitExceeded"
                    ));
            MailDeliveryException rateEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@163.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.SEND_FAILED, rateEx.getErrorType());
            assertTrue(rateEx.getMessage().contains("频繁"));

            when(sesClient.SendEmail(any(SendEmailRequest.class)))
                    .thenThrow(new TencentCloudSDKException(
                            "Frequency limit exceeded",
                            "req-freq-01",
                            "FailedOperation.FrequencyLimit"
                    ));
            MailDeliveryException freqEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@126.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.SEND_FAILED, freqEx.getErrorType());

            // 3. 网络超时（官方 SDK 将 IOException 包装进 TencentCloudSDKException）
            when(sesClient.SendEmail(any(SendEmailRequest.class)))
                    .thenThrow(new TencentCloudSDKException("", new SocketTimeoutException("Read timed out")));
            MailDeliveryException timeoutEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@outlook.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.SEND_FAILED, timeoutEx.getErrorType());
            assertTrue(timeoutEx.getMessage().contains("超时"));

            // 4. 网络连接失败
            when(sesClient.SendEmail(any(SendEmailRequest.class)))
                    .thenThrow(new TencentCloudSDKException("", new ConnectException("Connection refused")));
            MailDeliveryException connectEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@icloud.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.SEND_FAILED, connectEx.getErrorType());
            assertTrue(connectEx.getMessage().contains("连接失败"));

            // 5. 发件地址或模板未认证 / 不存在
            when(sesClient.SendEmail(any(SendEmailRequest.class)))
                    .thenThrow(new TencentCloudSDKException(
                            "Sender not verified",
                            "req-sender-01",
                            "FailedOperation.NotAuthenticatedSender"
                    ));
            MailDeliveryException senderEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@qq.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.NOT_CONFIGURED, senderEx.getErrorType());

            // 6. 返回缺少 MessageId 时不得伪造发送成功
            SendEmailResponse emptyResp = new SendEmailResponse();
            emptyResp.setRequestId("req-empty-msg");
            when(sesClient.SendEmail(any(SendEmailRequest.class))).thenReturn(emptyResp);
            MailDeliveryException missingMsgIdEx = assertThrows(MailDeliveryException.class,
                    () -> provider.send(new EmailMessage("user@qq.com", "疫苗预约系统注册验证码", "", null, Map.of("code", "654321"))));
            assertEquals(MailErrorType.SEND_FAILED, missingMsgIdEx.getErrorType());

            for (ILoggingEvent event : appender.list) {
                String msg = event.getFormattedMessage();
                assertFalse(msg.contains(TEST_SECRET_KEY), "异常日志不得泄漏 SecretKey");
                assertFalse(msg.contains(TEST_SECRET_ID), "异常日志不得泄漏 SecretId");
                assertFalse(msg.contains("654321"), "异常日志不得泄漏验证码明文");
            }
        } finally {
            providerLogger.detachAppender(appender);
        }
    }

    @Test
    void buildsRealOfficialSesClientConfiguration() {
        SesClient realClient = TencentCloudEmailProvider.defaultSesClient(
                TEST_SECRET_ID, TEST_SECRET_KEY, "ap-guangzhou", "ses.tencentcloudapi.com", 10);
        assertNotNull(realClient);
        assertEquals("ap-guangzhou", realClient.getRegion());
        assertEquals("ses.tencentcloudapi.com", realClient.getClientProfile().getHttpProfile().getEndpoint());
        assertEquals("TC3-HMAC-SHA256", realClient.getClientProfile().getSignMethod());
        assertEquals(10, realClient.getClientProfile().getHttpProfile().getConnTimeout());
        assertEquals(10, realClient.getClientProfile().getHttpProfile().getReadTimeout());
        assertEquals(10, realClient.getClientProfile().getHttpProfile().getWriteTimeout());
    }

    @Test
    void reportsSanitizedConfigSummaryWithoutLeakingSecretIdOrSecretKey() throws Exception {
        assertTrue(provider.isConfigured());
        assertTrue(provider.getMissingConfigFields().isEmpty());

        Map<String, Object> completeSummary = provider.getSanitizedConfigSummary();
        assertEquals("tencent", completeSummary.get("provider"));
        assertEquals(Boolean.TRUE, completeSummary.get("configured"));
        assertEquals(Boolean.TRUE, completeSummary.get("secretIdConfigured"));
        assertEquals(Boolean.TRUE, completeSummary.get("secretKeyConfigured"));
        assertEquals("ap-guangzhou", completeSummary.get("region"));
        assertEquals("ses.tencentcloudapi.com", completeSummary.get("endpoint"));
        assertEquals(74833L, completeSummary.get("templateId"));
        String completeJson = OBJECT_MAPPER.writeValueAsString(completeSummary);
        assertFalse(completeJson.contains(TEST_SECRET_ID), "脱敏配置摘要绝不得暴露 SecretId");
        assertFalse(completeJson.contains(TEST_SECRET_KEY), "脱敏配置摘要绝不得暴露 SecretKey");

        ReflectionTestUtils.setField(provider, "secretId", "");
        ReflectionTestUtils.setField(provider, "secretKey", "   ");
        ReflectionTestUtils.setField(provider, "templateId", 0L);

        assertFalse(provider.isConfigured());
        assertEquals(List.of("secretId", "secretKey", "templateId"), provider.getMissingConfigFields());
        Map<String, Object> incompleteSummary = provider.getSanitizedConfigSummary();
        assertEquals(Boolean.FALSE, incompleteSummary.get("configured"));
        assertEquals(Boolean.FALSE, incompleteSummary.get("secretIdConfigured"));
        assertEquals(Boolean.FALSE, incompleteSummary.get("secretKeyConfigured"));
        assertEquals(Boolean.FALSE, incompleteSummary.get("templateIdConfigured"));
    }

    private record ClientParams(
            String secretId,
            String secretKey,
            String region,
            String endpoint,
            int timeoutSeconds
    ) {
    }
}
