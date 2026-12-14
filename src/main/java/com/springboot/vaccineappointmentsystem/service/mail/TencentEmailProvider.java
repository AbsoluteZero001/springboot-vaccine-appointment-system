package com.springboot.vaccineappointmentsystem.service.mail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 基于腾讯云邮件推送（SES）API 3.0（{@code SendEmail} / {@code TC3-HMAC-SHA256}）的发件实现。
 *
 * <p>认证凭据仅来自服务端环境变量：支持 {@code MAIL_TENCENT_SECRET_ID} + {@code MAIL_API_KEY}（或
 * {@code MAIL_TENCENT_SECRET_KEY}），也支持将 {@code MAIL_API_KEY} 配置为 {@code SecretId:SecretKey} 形式。
 * 收件人邮箱由注册业务动态传入，支持 QQ、163、126、Outlook、Gmail、iCloud 及企业邮箱。</p>
 */
@Component
public class TencentEmailProvider implements EmailProvider {

    private static final Logger log = LoggerFactory.getLogger(TencentEmailProvider.class);
    private static final String PROVIDER_TYPE = "tencent";
    private static final String SERVICE = "ses";
    private static final String ACTION = "SendEmail";
    private static final String VERSION = "2020-10-02";
    private static final String ALGORITHM = "TC3-HMAC-SHA256";
    private static final String CONTENT_TYPE = "application/json; charset=utf-8";
    private static final String FRIENDLY_UNAVAILABLE_MSG = "系统邮件服务暂不可用，请稍后再试或联系管理员";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Clock clock;

    @Value("${app.mail.api-key:}")
    private String apiKey = "";

    @Value("${app.mail.tencent.secret-id:}")
    private String secretId = "";

    @Value("${app.mail.tencent.secret-key:}")
    private String secretKey = "";

    @Value("${app.mail.tencent.endpoint:ses.tencentcloudapi.com}")
    private String endpoint = "ses.tencentcloudapi.com";

    @Value("${app.mail.tencent.region:ap-guangzhou}")
    private String region = "ap-guangzhou";

    @Value("${app.mail.tencent.template-id:0}")
    private long templateId = 0L;

    @Value("${app.mail.tencent.timeout-ms:10000}")
    private int timeoutMs = 10000;

    @Value("${app.mail.from:}")
    private String from = "";

    @Value("${app.mail.from-name:疫苗预约系统}")
    private String fromName = "疫苗预约系统";

    private String scheme = "https";

    @Autowired
    public TencentEmailProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build(), Clock.systemUTC());
    }

    public TencentEmailProvider(ObjectMapper objectMapper, HttpClient httpClient, Clock clock) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public String getProviderType() {
        return PROVIDER_TYPE;
    }

    @Override
    public boolean isConfigured() {
        Credentials creds = resolveCredentials();
        return creds != null
                && notBlank(endpoint)
                && notBlank(region)
                && isValidFromConfig();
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

        Credentials creds = resolveCredentials();
        if (creds == null || !notBlank(endpoint) || !notBlank(region) || !isValidFromConfig()) {
            log.warn("腾讯云 SES 配置不完整，无法发送邮件: missing={}", describeMissingConfig(creds));
            throw new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        String payload = buildRequestPayload(recipient, message);
        URI uri = buildEndpointUri();
        String hostHeader = formatHostHeader(uri);
        long timestampSec = Instant.now(clock).getEpochSecond();
        String timestamp = String.valueOf(timestampSec);
        String authorization = buildAuthorization(creds, hostHeader, timestampSec, payload);

        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(Math.max(1000, timeoutMs)))
                .header("Authorization", authorization)
                .header("Content-Type", CONTENT_TYPE)
                .header("X-TC-Action", ACTION)
                .header("X-TC-Version", VERSION)
                .header("X-TC-Timestamp", timestamp)
                .header("X-TC-Region", region.trim())
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (HttpTimeoutException e) {
            log.warn("腾讯云 SES 请求超时 provider=tencent region={} to={} reason={}",
                    region, maskSafely(recipient), sanitizeSecret(creds, e.getMessage()));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "系统邮件服务连接超时，请稍后重试", e);
        } catch (ConnectException | UnknownHostException e) {
            log.warn("腾讯云 SES 网络连接失败 provider=tencent endpoint={} to={} reason={}",
                    endpoint, maskSafely(recipient), sanitizeSecret(creds, e.getMessage()));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "系统邮件服务连接失败，请稍后重试", e);
        } catch (IOException e) {
            log.warn("腾讯云 SES 网络异常 provider=tencent endpoint={} to={} reason={}",
                    endpoint, maskSafely(recipient), sanitizeSecret(creds, e.getMessage()));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("腾讯云 SES 请求被中断 provider=tencent to={}", maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试", e);
        }

        handleResponse(recipient, creds, response);
    }

    private void handleResponse(String recipient, Credentials creds, HttpResponse<String> response) {
        int statusCode = response.statusCode();
        String body = response.body();

        if (statusCode < 200 || statusCode >= 300) {
            log.warn("腾讯云 SES HTTP 响应异常 provider=tencent status={} to={}", statusCode, maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试");
        }
        if (!notBlank(body)) {
            log.warn("腾讯云 SES 返回空响应体 provider=tencent to={}", maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (JsonProcessingException e) {
            log.warn("腾讯云 SES 响应 JSON 解析失败 provider=tencent to={}", maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试", e);
        }

        JsonNode responseNode = root.path("Response");
        String requestId = responseNode.path("RequestId").asText("");
        JsonNode errorNode = responseNode.path("Error");

        if (!errorNode.isMissingNode() && !errorNode.isNull()) {
            String errorCode = errorNode.path("Code").asText("UnknownError");
            String errorMessage = sanitizeSecret(creds, errorNode.path("Message").asText(""));
            throw mapProviderError(recipient, errorCode, errorMessage, requestId);
        }

        String messageId = responseNode.path("MessageId").asText("");
        if (!notBlank(messageId)) {
            log.warn("腾讯云 SES 响应缺少 MessageId provider=tencent requestId={} to={}",
                    requestId, maskSafely(recipient));
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件发送失败，请稍后重试");
        }

        log.info("验证码邮件已通过腾讯云 SES 发送成功 provider=tencent region={} to={} messageId={} requestId={}",
                region, maskSafely(recipient), messageId, requestId);
    }

    private MailDeliveryException mapProviderError(String recipient, String errorCode,
                                                   String errorMessage, String requestId) {
        if (errorCode.startsWith("AuthFailure.")) {
            log.error("腾讯云 SES 身份认证失败 provider=tencent errorCode={} requestId={} to={} detail={}",
                    errorCode, requestId, maskSafely(recipient), errorMessage);
            return new MailDeliveryException(MailErrorType.AUTH_FAILED,
                    "系统邮件服务认证异常，请稍后再试或联系管理员");
        }

        if ("FailedOperation.NotAuthenticatedSender".equals(errorCode)
                || "InvalidParameterValue.InvalidEmailIdentity".equals(errorCode)) {
            log.error("腾讯云 SES 发件人未通过域名认证或配置无效 provider=tencent errorCode={} requestId={} from={} detail={}",
                    errorCode, requestId, maskSafely(extractEmailAddress(from)), errorMessage);
            return new MailDeliveryException(MailErrorType.NOT_CONFIGURED, FRIENDLY_UNAVAILABLE_MSG);
        }

        if ("InvalidParameterValue.IllegalEmail".equals(errorCode)
                || "InvalidParameterValue.WrongFormatEmail".equals(errorCode)) {
            log.warn("腾讯云 SES 收件人邮箱格式被拒 provider=tencent errorCode={} requestId={} to={} detail={}",
                    errorCode, requestId, maskSafely(recipient), errorMessage);
            return new MailDeliveryException(MailErrorType.INVALID_ADDRESS,
                    "邮箱格式不正确，请填写真实可收信的邮箱");
        }

        log.warn("腾讯云 SES 邮件发送失败 provider=tencent errorCode={} requestId={} to={} detail={}",
                errorCode, requestId, maskSafely(recipient), errorMessage);
        return new MailDeliveryException(MailErrorType.SEND_FAILED,
                "验证码邮件发送失败，请确认邮箱地址正确或稍后重试");
    }

    private String buildRequestPayload(String recipient, EmailMessage message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("FromEmailAddress", formatFromEmailAddress());
        body.put("Destination", List.of(recipient));
        body.put("Subject", message.subject());
        body.put("TriggerType", 1);

        if (templateId > 0) {
            Map<String, Object> template = new LinkedHashMap<>();
            template.put("TemplateID", templateId);
            template.put("TemplateData", serializeJson(message.templateParams()));
            body.put("Template", template);
        } else {
            Map<String, String> simple = new LinkedHashMap<>();
            if (notBlank(message.htmlContent())) {
                simple.put("Html", Base64.getEncoder()
                        .encodeToString(message.htmlContent().getBytes(StandardCharsets.UTF_8)));
            }
            if (notBlank(message.plainText())) {
                simple.put("Text", Base64.getEncoder()
                        .encodeToString(message.plainText().getBytes(StandardCharsets.UTF_8)));
            }
            body.put("Simple", simple);
        }
        return serializeJson(body);
    }

    private String serializeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "验证码邮件构建失败，请稍后重试", e);
        }
    }

    String buildAuthorization(Credentials creds, String hostHeader, long timestampSec, String payload) {
        try {
            String date = LocalDate.ofInstant(Instant.ofEpochSecond(timestampSec), ZoneOffset.UTC)
                    .format(DateTimeFormatter.ISO_LOCAL_DATE);
            String canonicalHeaders = "content-type:" + CONTENT_TYPE + "\n"
                    + "host:" + hostHeader.toLowerCase(Locale.ROOT) + "\n"
                    + "x-tc-action:" + ACTION.toLowerCase(Locale.ROOT) + "\n";
            String signedHeaders = "content-type;host;x-tc-action";
            String hashedPayload = sha256Hex(payload);

            String canonicalRequest = "POST\n"
                    + "/\n"
                    + "\n"
                    + canonicalHeaders + "\n"
                    + signedHeaders + "\n"
                    + hashedPayload;

            String credentialScope = date + "/" + SERVICE + "/tc3_request";
            String stringToSign = ALGORITHM + "\n"
                    + timestampSec + "\n"
                    + credentialScope + "\n"
                    + sha256Hex(canonicalRequest);

            byte[] secretDate = hmacSha256(("TC3" + creds.secretKey()).getBytes(StandardCharsets.UTF_8), date);
            byte[] secretService = hmacSha256(secretDate, SERVICE);
            byte[] secretSigning = hmacSha256(secretService, "tc3_request");
            String signature = toHexLower(hmacSha256(secretSigning, stringToSign));

            return ALGORITHM + " "
                    + "Credential=" + creds.secretId() + "/" + credentialScope + ", "
                    + "SignedHeaders=" + signedHeaders + ", "
                    + "Signature=" + signature;
        } catch (GeneralSecurityException e) {
            throw new MailDeliveryException(MailErrorType.SEND_FAILED, "邮件签名计算失败，请稍后重试", e);
        }
    }

    private URI buildEndpointUri() {
        String clean = endpoint.trim();
        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            return URI.create(clean.endsWith("/") ? clean : clean + "/");
        }
        return URI.create(scheme + "://" + clean + "/");
    }

    private static String formatHostHeader(URI uri) {
        return uri.getPort() > 0 ? uri.getHost() + ":" + uri.getPort() : uri.getHost();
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
        String address = extractEmailAddress(from);
        return EmailVerificationService.isValidEmail(address);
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

    /**
     * 解析腾讯云 API 凭据：
     * 1. 若配置了 {@code secretId}，密钥优先取 {@code secretKey}，否则回退 {@code apiKey}；
     * 2. 若未单独配置 {@code secretId}，支持在 {@code apiKey} 中以 {@code SecretId:SecretKey} 形式传入。
     */
    Credentials resolveCredentials() {
        String id = trimToNull(secretId);
        String key = trimToNull(secretKey);
        String unified = trimToNull(apiKey);

        if (id != null) {
            String resolvedKey = key != null ? key : unified;
            if (resolvedKey != null) {
                return new Credentials(id, resolvedKey);
            }
            return null;
        }

        if (unified != null) {
            int colon = unified.indexOf(':');
            if (colon > 0 && colon < unified.length() - 1) {
                String parsedId = unified.substring(0, colon).trim();
                String parsedKey = unified.substring(colon + 1).trim();
                if (!parsedId.isEmpty() && !parsedKey.isEmpty()) {
                    return new Credentials(parsedId, parsedKey);
                }
            }
        }
        return null;
    }

    private String describeMissingConfig(Credentials creds) {
        List<String> missing = new ArrayList<>();
        if (creds == null) {
            if (!notBlank(secretId) && (!notBlank(apiKey) || !apiKey.contains(":"))) {
                missing.add("secretId");
            }
            if (!notBlank(secretKey) && !notBlank(apiKey)) {
                missing.add("apiKey/secretKey");
            }
        }
        if (!notBlank(endpoint)) {
            missing.add("endpoint");
        }
        if (!notBlank(region)) {
            missing.add("region");
        }
        if (!isValidFromConfig()) {
            missing.add("from");
        }
        return missing.isEmpty() ? "unknown" : String.join(",", missing);
    }

    private static byte[] hmacSha256(byte[] key, String msg) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(msg.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(String input) throws GeneralSecurityException {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return toHexLower(md.digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    private static String toHexLower(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private String sanitizeSecret(Credentials creds, String text) {
        if (text == null) {
            return "";
        }
        String result = text;
        if (creds != null) {
            if (notBlank(creds.secretKey())) {
                result = result.replace(creds.secretKey(), "***");
            }
            if (notBlank(creds.secretId())) {
                result = result.replace(creds.secretId(), "***");
            }
        }
        if (notBlank(apiKey)) {
            result = result.replace(apiKey.trim(), "***");
        }
        return result;
    }

    private static String maskSafely(String email) {
        return notBlank(email) ? EmailVerificationService.maskEmail(email) : "<empty>";
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean notBlank(String value) {
        return value != null && !value.trim().isEmpty();
    }

    record Credentials(String secretId, String secretKey) {
    }
}
