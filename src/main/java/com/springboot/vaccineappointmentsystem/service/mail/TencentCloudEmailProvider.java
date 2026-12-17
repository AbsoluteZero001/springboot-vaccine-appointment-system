package com.springboot.vaccineappointmentsystem.service.mail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.tencentcloudapi.common.Credential;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.common.profile.ClientProfile;
import com.tencentcloudapi.common.profile.HttpProfile;
import com.tencentcloudapi.ses.v20201002.SesClient;
import com.tencentcloudapi.ses.v20201002.models.SendEmailRequest;
import com.tencentcloudapi.ses.v20201002.models.SendEmailResponse;
import com.tencentcloudapi.ses.v20201002.models.Template;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;

/**
 * 基于腾讯云官方 Java SDK（{@code tencentcloud-sdk-java-ses} / {@code 2020-10-02}）的 SES 邮件推送实现。
 *
 * <p>仅通过已审核通过的邮件模板（{@code TemplateID} + {@code TemplateData}）调用 {@code SendEmail} 接口，
 * 不使用已废弃的 {@code Simple} 正文参数；每次仅向单个动态收件人投递验证码，不暴露任何 API 密钥给前端，
 * 且日志绝不输出 {@code SecretKey} 或验证码明文。</p>
 */
@Component
public class TencentCloudEmailProvider implements EmailProvider {

    private static final Logger log = LoggerFactory.getLogger(TencentCloudEmailProvider.class);
    private static final String PROVIDER_TYPE = "tencent";
    private static final long TRIGGER_TYPE_VERIFICATION = 1L;
    private static final String DEFAULT_SUBJECT = "疫苗预约系统注册验证码";
    private static final String DEFAULT_FROM_NAME = "疫苗预约";
    private static final String FRIENDLY_UNAVAILABLE_MSG = "系统邮件服务暂不可用，请稍后再试或联系管理员";

    private final ObjectMapper objectMapper;
    private final SesClientFactory sesClientFactory;
    private volatile CachedSesClient cachedClient;

    @Value("${app.mail.tencent.secret-id:}")
    private String secretId = "";

    @Value("${app.mail.tencent.secret-key:}")
    private String secretKey = "";

    @Value("${app.mail.tencent.region:ap-guangzhou}")
    private String region = "ap-guangzhou";

    @Value("${app.mail.tencent.endpoint:ses.tencentcloudapi.com}")
    private String endpoint = "ses.tencentcloudapi.com";

    @Value("${app.mail.tencent.from:verify@notify.evezero.cn}")
    private String from = "verify@notify.evezero.cn";

    @Value("${app.mail.tencent.from-name:疫苗预约}")
    private String fromName = DEFAULT_FROM_NAME;

    @Value("${app.mail.tencent.template-id:74833}")
    private long templateId = 74833L;

    @Value("${app.mail.tencent.subject:疫苗预约系统注册验证码}")
    private String defaultSubject = DEFAULT_SUBJECT;

    @Value("${app.mail.tencent.timeout-seconds:5}")
    private int timeoutSeconds = 5;

    @Value("${app.mail.tencent.call-timeout-seconds:12}")
    private int callTimeoutSeconds = 12;

    @Autowired
    public TencentCloudEmailProvider(ObjectMapper objectMapper) {
        this(objectMapper, TencentCloudEmailProvider::defaultSesClient);
    }

    TencentCloudEmailProvider(ObjectMapper objectMapper, SesClientFactory sesClientFactory) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.sesClientFactory = Objects.requireNonNull(sesClientFactory, "sesClientFactory must not be null");
    }

    @Override
    public String getProviderType() {
        return PROVIDER_TYPE;
    }

    @Override
    public boolean isConfigured() {
        return notBlank(secretId)
                && notBlank(secretKey)
                && notBlank(region)
                && notBlank(normalizeEndpoint(endpoint))
                && isValidFromConfig()
                && templateId > 0;
    }

    @Override
    public void send(EmailMessage message) {
        if (message == null || !notBlank(message.to())) {
            throw new MailDeliveryException(MailErrorType.INVALID_ADDRESS, "邮箱不能为空");
        }
        String recipient = EmailVerificationService.normalize(message.to());
        if (!EmailVerificationService.isValidEmail(recipient)) {
            throw new MailDeliveryException(MailErrorType.INVALID_ADDRESS, "邮箱格式不正确，请填写真实可收信的邮箱");
        }

        if (!isConfigured()) {
            log.warn("腾讯云 SES 配置不完整，无法发送邮件: missing={}", describeMissingConfig());
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        String code = message.templateParams().get("code");
        if (!notBlank(code)) {
            log.warn("腾讯云 SES 模板参数缺少验证码 code，已拒绝发送 to={}", maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件构建失败，请稍后重试");
        }

        SendEmailRequest request = buildSendEmailRequest(recipient, message, code.trim());
        SesClient client = getOrCreateClient();

        SendEmailResponse response;
        try {
            response = client.SendEmail(request);
        } catch (TencentCloudSDKException e) {
            throw classifySdkException(recipient, e);
        } catch (RuntimeException e) {
            log.error("腾讯云 SES 调用出现未预期异常 provider=tencent region={} to={} reason={}",
                    region.trim(), maskSafely(recipient), sanitizeSecret(e.getMessage()));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试", e);
        }

        if (response == null || !notBlank(response.getMessageId())) {
            String requestId = response == null ? "" : nullToEmpty(response.getRequestId());
            log.warn("腾讯云 SES 响应缺少 MessageId provider=tencent region={} requestId={} to={}",
                    region.trim(), requestId, maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试");
        }

        log.info("验证码邮件已通过腾讯云 SES 发送成功 provider=tencent region={} templateId={} to={} messageId={} requestId={}",
                region.trim(), templateId, maskSafely(recipient),
                response.getMessageId(), nullToEmpty(response.getRequestId()));
    }

    SendEmailRequest buildSendEmailRequest(String recipient, EmailMessage message, String code) {
        SendEmailRequest request = new SendEmailRequest();
        request.setFromEmailAddress(formatFromEmailAddress());
        // 每次仅向单个动态收件人发送，不使用群发模式
        request.setDestination(new String[]{recipient});
        request.setSubject(resolveSubject(message.subject()));
        request.setTriggerType(TRIGGER_TYPE_VERIFICATION);

        Template template = new Template();
        template.setTemplateID(templateId);
        template.setTemplateData(serializeTemplateData(code));
        request.setTemplate(template);
        return request;
    }

    private String serializeTemplateData(String code) {
        try {
            return objectMapper.writeValueAsString(Map.of("code", code));
        } catch (JsonProcessingException e) {
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件构建失败，请稍后重试", e);
        }
    }

    private String resolveSubject(String messageSubject) {
        if (notBlank(messageSubject)) {
            return messageSubject.trim();
        }
        return notBlank(defaultSubject) ? defaultSubject.trim() : DEFAULT_SUBJECT;
    }

    private String formatFromEmailAddress() {
        String trimmedFrom = from.trim();
        if (trimmedFrom.contains("<") && trimmedFrom.contains(">")) {
            return trimmedFrom;
        }
        String alias = notBlank(fromName)
                ? fromName.trim().replace(":", " ").replace("<", "").replace(">", "").trim()
                : "";
        return alias.isEmpty() ? trimmedFrom : alias + " <" + trimmedFrom + ">";
    }

    private boolean isValidFromConfig() {
        return EmailVerificationService.isValidEmail(extractEmailAddress(from));
    }

    private static String extractEmailAddress(String rawFrom) {
        if (!notBlank(rawFrom)) {
            return "";
        }
        String trimmed = rawFrom.trim();
        int lt = trimmed.indexOf('<');
        int gt = trimmed.lastIndexOf('>');
        if (lt >= 0 && gt > lt) {
            return EmailVerificationService.normalize(trimmed.substring(lt + 1, gt));
        }
        return EmailVerificationService.normalize(trimmed);
    }

    private SesClient getOrCreateClient() {
        String id = secretId.trim();
        String key = secretKey.trim();
        String reg = region.trim();
        String ep = normalizeEndpoint(endpoint);
        int timeout = Math.max(1, timeoutSeconds);
        int callTimeout = resolveEffectiveCallTimeout(timeout);

        CachedSesClient current = this.cachedClient;
        if (current != null && current.matches(id, key, reg, ep, timeout, callTimeout)) {
            return current.client();
        }

        synchronized (this) {
            current = this.cachedClient;
            if (current != null && current.matches(id, key, reg, ep, timeout, callTimeout)) {
                return current.client();
            }
            SesClient client = sesClientFactory instanceof ExtendedSesClientFactory ext
                    ? ext.create(id, key, reg, ep, timeout, callTimeout)
                    : sesClientFactory.create(id, key, reg, ep, timeout);
            this.cachedClient = new CachedSesClient(id, key, reg, ep, timeout, callTimeout, client);
            return client;
        }
    }

    int resolveEffectiveCallTimeout(int ioTimeoutSeconds) {
        return Math.max(ioTimeoutSeconds, Math.max(1, callTimeoutSeconds));
    }

    static SesClient defaultSesClient(String secretId, String secretKey,
                                      String region, String endpoint, int timeoutSeconds) {
        return defaultSesClient(secretId, secretKey, region, endpoint, timeoutSeconds, Math.max(12, timeoutSeconds + 2));
    }

    static SesClient defaultSesClient(String secretId, String secretKey,
                                      String region, String endpoint,
                                      int timeoutSeconds, int callTimeoutSeconds) {
        Credential cred = new Credential(secretId, secretKey);
        int effectiveTimeout = Math.max(1, timeoutSeconds);
        int effectiveCallTimeout = Math.max(effectiveTimeout, callTimeoutSeconds);

        // 显式禁用 OkHttp 默认连接失败重试并设置总调用超时，确保单次发信总耗时严格受控在分布式锁 TTL 内
        okhttp3.OkHttpClient okHttpClient = new okhttp3.OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(effectiveTimeout))
                .readTimeout(Duration.ofSeconds(effectiveTimeout))
                .writeTimeout(Duration.ofSeconds(effectiveTimeout))
                .callTimeout(Duration.ofSeconds(effectiveCallTimeout))
                .retryOnConnectionFailure(false)
                .build();

        HttpProfile httpProfile = new HttpProfile();
        httpProfile.setEndpoint(endpoint);
        httpProfile.setConnTimeout(effectiveTimeout);
        httpProfile.setReadTimeout(effectiveTimeout);
        httpProfile.setWriteTimeout(effectiveTimeout);
        httpProfile.setHttpClient(okHttpClient);

        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setSignMethod(ClientProfile.SIGN_TC3_256);
        clientProfile.setHttpProfile(httpProfile);
        return new SesClient(cred, region, clientProfile);
    }

    private MailDeliveryException classifySdkException(String recipient, TencentCloudSDKException e) {
        String errorCode = nullToEmpty(e.getErrorCode()).trim();
        String requestId = nullToEmpty(e.getRequestId()).trim();
        String safeDetail = sanitizeSecret(e.getMessage());

        if (isAuthFailure(errorCode)) {
            log.error("腾讯云 SES 身份认证失败 provider=tencent region={} errorCode={} requestId={} to={} detail={}",
                    region.trim(), errorCode, requestId, maskSafely(recipient), safeDetail);
            return new MailDeliveryException(MailErrorType.AUTH_FAILED,
                    "系统邮件服务认证异常，请稍后再试或联系管理员", e);
        }

        if (isConfigFailure(errorCode)) {
            log.error("腾讯云 SES 发件人或模板配置无效 provider=tencent region={} errorCode={} requestId={} from={} templateId={} detail={}",
                    region.trim(), errorCode, requestId, maskSafely(extractEmailAddress(from)), templateId, safeDetail);
            return new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG, e);
        }

        if (isInvalidRecipient(errorCode)) {
            log.warn("腾讯云 SES 收件人邮箱格式被拒 provider=tencent errorCode={} requestId={} to={} detail={}",
                    errorCode, requestId, maskSafely(recipient), safeDetail);
            return new MailDeliveryException(MailErrorType.INVALID_ADDRESS,
                    "邮箱格式不正确，请填写真实可收信的邮箱", e);
        }

        if (isRateLimited(errorCode)) {
            log.warn("腾讯云 SES 触发发送频率限制 provider=tencent region={} errorCode={} requestId={} to={} detail={}",
                    region.trim(), errorCode, requestId, maskSafely(recipient), safeDetail);
            return new MailDeliveryException(MailErrorType.SEND_FAILED,
                    "邮件发送请求过于频繁，请稍后重试", e);
        }

        if (isTimeoutException(e, safeDetail)) {
            log.warn("腾讯云 SES 请求超时 provider=tencent region={} endpoint={} requestId={} to={} detail={}",
                    region.trim(), normalizeEndpoint(endpoint), requestId, maskSafely(recipient), safeDetail);
            return new MailDeliveryException(MailErrorType.SEND_FAILED,
                    "系统邮件服务连接超时，请稍后重试", e);
        }

        if (isNetworkConnectionFailure(e)) {
            log.warn("腾讯云 SES 网络连接失败 provider=tencent region={} endpoint={} requestId={} to={} detail={}",
                    region.trim(), normalizeEndpoint(endpoint), requestId, maskSafely(recipient), safeDetail);
            return new MailDeliveryException(MailErrorType.SEND_FAILED,
                    "系统邮件服务连接失败，请稍后重试", e);
        }

        log.warn("腾讯云 SES 邮件发送失败 provider=tencent region={} errorCode={} requestId={} to={} detail={}",
                region.trim(), errorCode, requestId, maskSafely(recipient), safeDetail);
        return new MailDeliveryException(MailErrorType.SEND_FAILED,
                "验证码邮件发送失败，请确认邮箱地址正确或稍后重试", e);
    }

    private static boolean isAuthFailure(String errorCode) {
        return errorCode.startsWith("AuthFailure.")
                || "AuthFailure".equals(errorCode)
                || errorCode.startsWith("UnauthorizedOperation");
    }

    private static boolean isConfigFailure(String errorCode) {
        return "FailedOperation.NotAuthenticatedSender".equals(errorCode)
                || "InvalidParameterValue.InvalidEmailIdentity".equals(errorCode)
                || "InvalidParameterValue.TemplateNotExist".equals(errorCode)
                || "InvalidParameterValue.InvalidTemplateID".equals(errorCode)
                || "FailedOperation.TemplateNotApproved".equals(errorCode);
    }

    private static boolean isInvalidRecipient(String errorCode) {
        return "InvalidParameterValue.IllegalEmail".equals(errorCode)
                || "InvalidParameterValue.WrongFormatEmail".equals(errorCode);
    }

    private static boolean isRateLimited(String errorCode) {
        return errorCode.startsWith("RequestLimitExceeded")
                || "FailedOperation.FrequencyLimit".equals(errorCode)
                || "FailedOperation.ExceedSendLimit".equals(errorCode)
                || "FailedOperation.TemporaryBlocked".equals(errorCode);
    }

    private static boolean isTimeoutException(Throwable root, String safeDetail) {
        for (Throwable t : collectCauses(root)) {
            if (t instanceof SocketTimeoutException
                    || t instanceof HttpTimeoutException
                    || t instanceof InterruptedIOException) {
                return true;
            }
        }
        String lower = safeDetail.toLowerCase(Locale.ROOT);
        return lower.contains("timed out") || lower.contains("timeout");
    }

    private static boolean isNetworkConnectionFailure(Throwable root) {
        for (Throwable t : collectCauses(root)) {
            if (t instanceof ConnectException
                    || t instanceof UnknownHostException
                    || t instanceof SSLException
                    || t instanceof IOException) {
                return true;
            }
        }
        return false;
    }

    private static List<Throwable> collectCauses(Throwable root) {
        List<Throwable> result = new ArrayList<>();
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Queue<Throwable> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            Throwable current = queue.poll();
            if (current == null || !visited.add(current)) {
                continue;
            }
            result.add(current);
            if (current.getCause() != null) {
                queue.add(current.getCause());
            }
        }
        return result;
    }

    /** 返回缺失或不合法的 SES 配置字段名（不含任何密钥原文）。 */
    @Override
    public List<String> getMissingConfigFields() {
        List<String> missing = new ArrayList<>();
        if (!notBlank(secretId)) {
            missing.add("secretId");
        }
        if (!notBlank(secretKey)) {
            missing.add("secretKey");
        }
        if (!notBlank(region)) {
            missing.add("region");
        }
        if (!notBlank(normalizeEndpoint(endpoint))) {
            missing.add("endpoint");
        }
        if (!isValidFromConfig()) {
            missing.add("from");
        }
        if (templateId <= 0) {
            missing.add("templateId");
        }
        return List.copyOf(missing);
    }

    /** 返回脱敏后的腾讯云 SES 配置摘要（绝不输出 SecretId/SecretKey 原文）。 */
    @Override
    public Map<String, Object> getSanitizedConfigSummary() {
        List<String> missing = getMissingConfigFields();
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("provider", PROVIDER_TYPE);
        summary.put("configured", missing.isEmpty());
        summary.put("secretIdConfigured", notBlank(secretId));
        summary.put("secretKeyConfigured", notBlank(secretKey));
        summary.put("regionConfigured", notBlank(region));
        summary.put("region", notBlank(region) ? region.trim() : "");
        summary.put("endpoint", normalizeEndpoint(endpoint));
        summary.put("fromConfigured", isValidFromConfig());
        summary.put("fromMasked", maskSafely(extractEmailAddress(from)));
        summary.put("templateIdConfigured", templateId > 0);
        summary.put("templateId", templateId > 0 ? templateId : null);
        summary.put("timeoutSeconds", Math.max(1, timeoutSeconds));
        summary.put("callTimeoutSeconds", resolveEffectiveCallTimeout(Math.max(1, timeoutSeconds)));
        summary.put("missingFields", missing);
        return Collections.unmodifiableMap(summary);
    }

    private String describeMissingConfig() {
        List<String> missing = getMissingConfigFields();
        return missing.isEmpty() ? "unknown" : String.join(",", missing);
    }

    private String sanitizeSecret(String text) {
        if (text == null) {
            return "";
        }
        String result = text;
        if (notBlank(secretKey)) {
            result = result.replace(secretKey.trim(), "***");
        }
        if (notBlank(secretId)) {
            result = result.replace(secretId.trim(), "***");
        }
        return result;
    }

    private static String normalizeEndpoint(String rawEndpoint) {
        if (!notBlank(rawEndpoint)) {
            return "";
        }
        String cleaned = rawEndpoint.trim();
        if (cleaned.startsWith("https://")) {
            cleaned = cleaned.substring("https://".length());
        } else if (cleaned.startsWith("http://")) {
            cleaned = cleaned.substring("http://".length());
        }
        while (cleaned.endsWith("/")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        return cleaned;
    }

    private static String maskSafely(String email) {
        return notBlank(email) ? EmailVerificationService.maskEmail(email) : "<empty>";
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    @FunctionalInterface
    interface SesClientFactory {
        SesClient create(String secretId, String secretKey, String region, String endpoint, int timeoutSeconds);
    }

    interface ExtendedSesClientFactory extends SesClientFactory {
        SesClient create(String secretId, String secretKey, String region, String endpoint,
                         int timeoutSeconds, int callTimeoutSeconds);

        @Override
        default SesClient create(String secretId, String secretKey, String region, String endpoint, int timeoutSeconds) {
            return create(secretId, secretKey, region, endpoint, timeoutSeconds, Math.max(12, timeoutSeconds + 2));
        }
    }

    private record CachedSesClient(
            String secretId,
            String secretKey,
            String region,
            String endpoint,
            int timeoutSeconds,
            int callTimeoutSeconds,
            SesClient client
    ) {
        boolean matches(String id, String key, String reg, String ep, int timeout, int callTimeout) {
            return Objects.equals(secretId, id)
                    && Objects.equals(secretKey, key)
                    && Objects.equals(region, reg)
                    && Objects.equals(endpoint, ep)
                    && timeoutSeconds == timeout
                    && callTimeoutSeconds == callTimeout;
        }
    }
}
