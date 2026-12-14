package com.springboot.vaccineappointmentsystem.service.mail;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TencentEmailProviderTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC);

    private HttpClient httpClient;
    private TencentEmailProvider provider;

    @BeforeEach
    void setUp() {
        httpClient = mock(HttpClient.class);
        provider = new TencentEmailProvider(OBJECT_MAPPER, httpClient, FIXED_CLOCK);
        ReflectionTestUtils.setField(provider, "apiKey", "TEST_ONLY_ID:TEST_ONLY_KEY");
        ReflectionTestUtils.setField(provider, "endpoint", "ses.tencentcloudapi.com");
        ReflectionTestUtils.setField(provider, "region", "ap-guangzhou");
        ReflectionTestUtils.setField(provider, "from", "noreply@mail.example.com");
        ReflectionTestUtils.setField(provider, "fromName", "疫苗预约系统");
        ReflectionTestUtils.setField(provider, "templateId", 0L);
        ReflectionTestUtils.setField(provider, "timeoutMs", 10000);
    }

    @Test
    void supportsBothCombinedApiKeyAndSeparateSecretIdAndApiKey() {
        assertTrue(provider.isConfigured());
        TencentEmailProvider.Credentials combined = provider.resolveCredentials();
        assertNotNull(combined);
        assertEquals("TEST_ONLY_ID", combined.secretId());
        assertEquals("TEST_ONLY_KEY", combined.secretKey());

        ReflectionTestUtils.setField(provider, "secretId", "AKIDseparate999");
        ReflectionTestUtils.setField(provider, "apiKey", "rawSecretOnly888");
        ReflectionTestUtils.setField(provider, "secretKey", "");
        assertTrue(provider.isConfigured());
        TencentEmailProvider.Credentials separate = provider.resolveCredentials();
        assertNotNull(separate);
        assertEquals("AKIDseparate999", separate.secretId());
        assertEquals("rawSecretOnly888", separate.secretKey());
    }

    @Test
    void rejectsMissingApiKeyOrInvalidFromWithoutLeakingSecrets() throws Exception {
        ReflectionTestUtils.setField(provider, "apiKey", "");
        ReflectionTestUtils.setField(provider, "secretId", "");
        ReflectionTestUtils.setField(provider, "secretKey", "");

        assertFalse(provider.isConfigured());

        MailDeliveryException ex = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@qq.com", "subject", "code", "<p>code</p>")));
        assertEquals(MailErrorType.NOT_CONFIGURED, ex.getErrorType());
        assertFalse(ex.getMessage().contains("MAIL_API_KEY"));
        assertFalse(ex.getMessage().contains("Secret"));
        verifyNoInteractions(httpClient);

        // 仅提供无法拆分的单段密钥且缺少 secretId 时也应视为未配置
        ReflectionTestUtils.setField(provider, "apiKey", "only-one-token-without-colon");
        assertFalse(provider.isConfigured());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsToDynamicRecipientsAcrossMajorEmailProvidersWithTc3Signature() throws Exception {
        HttpResponse<String> okResp = mock(HttpResponse.class);
        when(okResp.statusCode()).thenReturn(200);
        when(okResp.body()).thenReturn("""
                {"Response":{"MessageId":"msg-ok-001","RequestId":"req-001"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(okResp);

        for (String recipient : List.of(
                "123456@qq.com",
                "user@163.com",
                "user@126.com",
                "user@outlook.com",
                "user@hotmail.com",
                "user@gmail.com",
                "user@icloud.com",
                "staff@corp.com.cn"
        )) {
            provider.send(new EmailMessage(
                    recipient,
                    "【疫苗预约系统】注册邮箱验证码",
                    "您的验证码是 123456",
                    "<p>123456</p>",
                    Map.of("code", "123456", "expireMinutes", "10")
            ));
        }

        ArgumentCaptor<HttpRequest> reqCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient, times(8)).send(reqCaptor.capture(), any());

        List<HttpRequest> sentRequests = reqCaptor.getAllValues();
        HttpRequest first = sentRequests.get(0);
        assertEquals("https://ses.tencentcloudapi.com/", first.uri().toString());
        assertEquals("SendEmail", first.headers().firstValue("X-TC-Action").orElse(""));
        assertEquals("2020-10-02", first.headers().firstValue("X-TC-Version").orElse(""));
        assertEquals("ap-guangzhou", first.headers().firstValue("X-TC-Region").orElse(""));

        String auth = first.headers().firstValue("Authorization").orElse("");
        assertTrue(auth.startsWith("TC3-HMAC-SHA256 Credential=TEST_ONLY_ID/2026-12-14/ses/tc3_request, "));
        assertTrue(auth.contains("SignedHeaders=content-type;host;x-tc-action, Signature="));

        String body = readBody(first);
        JsonNode json = OBJECT_MAPPER.readTree(body);
        assertEquals("疫苗预约系统 <noreply@mail.example.com>", json.path("FromEmailAddress").asText());
        assertEquals("123456@qq.com", json.path("Destination").get(0).asText());
        assertEquals(1, json.path("TriggerType").asInt());
        assertEquals("<p>123456</p>",
                new String(Base64.getDecoder().decode(json.path("Simple").path("Html").asText()), StandardCharsets.UTF_8));
        assertEquals("user@gmail.com", OBJECT_MAPPER.readTree(readBody(sentRequests.get(5))).path("Destination").get(0).asText());
    }

    @Test
    @SuppressWarnings("unchecked")
    void usesTemplatePayloadWhenTemplateIdIsConfigured() throws Exception {
        ReflectionTestUtils.setField(provider, "templateId", 98765L);

        HttpResponse<String> okResp = mock(HttpResponse.class);
        when(okResp.statusCode()).thenReturn(200);
        when(okResp.body()).thenReturn("""
                {"Response":{"MessageId":"msg-tpl-001","RequestId":"req-tpl"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(okResp);

        provider.send(new EmailMessage(
                "user@outlook.com",
                "【疫苗预约系统】注册邮箱验证码",
                "plain",
                "<p>html</p>",
                Map.of("code", "654321", "expireMinutes", "10")
        ));

        ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(httpClient).send(captor.capture(), any());
        JsonNode json = OBJECT_MAPPER.readTree(readBody(captor.getValue()));
        assertTrue(json.path("Simple").isMissingNode());
        assertEquals(98765L, json.path("Template").path("TemplateID").asLong());
        JsonNode templateData = OBJECT_MAPPER.readTree(json.path("Template").path("TemplateData").asText());
        assertEquals("654321", templateData.path("code").asText());
        assertEquals("10", templateData.path("expireMinutes").asText());
    }

    @Test
    @SuppressWarnings("unchecked")
    void classifiesProviderErrorsAndTimeoutsWithoutExposingApiKey() throws Exception {
        HttpResponse<String> authErr = mock(HttpResponse.class);
        when(authErr.statusCode()).thenReturn(200);
        when(authErr.body()).thenReturn("""
                {"Response":{"Error":{"Code":"AuthFailure.SignatureFailure","Message":"Signature invalid for TEST_ONLY_KEY"},"RequestId":"req-auth"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(authErr);

        MailDeliveryException authEx = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@gmail.com", "sub", "txt", null)));
        assertEquals(MailErrorType.AUTH_FAILED, authEx.getErrorType());
        assertFalse(authEx.getMessage().contains("TEST_ONLY_KEY"));
        assertFalse(authEx.getMessage().contains("AKID"));

        HttpResponse<String> senderErr = mock(HttpResponse.class);
        when(senderErr.statusCode()).thenReturn(200);
        when(senderErr.body()).thenReturn("""
                {"Response":{"Error":{"Code":"FailedOperation.NotAuthenticatedSender","Message":"Sender not verified"},"RequestId":"req-sender"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(senderErr);

        MailDeliveryException senderEx = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@163.com", "sub", "txt", null)));
        assertEquals(MailErrorType.NOT_CONFIGURED, senderEx.getErrorType());

        HttpResponse<String> blockedErr = mock(HttpResponse.class);
        when(blockedErr.statusCode()).thenReturn(200);
        when(blockedErr.body()).thenReturn("""
                {"Response":{"Error":{"Code":"FailedOperation.TemporaryBlocked","Message":"Frequency limit"},"RequestId":"req-block"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(blockedErr);

        MailDeliveryException sendEx = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@qq.com", "sub", "txt", null)));
        assertEquals(MailErrorType.SEND_FAILED, sendEx.getErrorType());

        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("connect timed out"));
        MailDeliveryException timeoutEx = assertThrows(MailDeliveryException.class,
                () -> provider.send(new EmailMessage("user@outlook.com", "sub", "txt", null)));
        assertEquals(MailErrorType.SEND_FAILED, timeoutEx.getErrorType());
        assertTrue(timeoutEx.getMessage().contains("超时"));
    }

    private static String readBody(HttpRequest request) {
        HttpRequest.BodyPublisher publisher = request.bodyPublisher().orElseThrow();
        StringBuilder sb = new StringBuilder();
        publisher.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                sb.append(StandardCharsets.UTF_8.decode(item));
            }

            @Override
            public void onError(Throwable throwable) {
                throw new RuntimeException(throwable);
            }

            @Override
            public void onComplete() {
            }
        });
        return sb.toString();
    }
}
