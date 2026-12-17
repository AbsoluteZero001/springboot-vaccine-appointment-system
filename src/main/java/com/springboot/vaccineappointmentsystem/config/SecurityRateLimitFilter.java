package com.springboot.vaccineappointmentsystem.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.service.security.ClientIpResolver;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitResponseHelper;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.BatchRateLimitDecision;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaMode;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaSpec;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * 应用入口安全与全局限流过滤器。
 *
 * <p>在进入 Spring Security / Controller 之前完成：
 * <ul>
 *   <li>URL 长度上限校验；</li>
 *   <li>非文件上传接口 JSON 请求体大小限制（含无 Content-Length 的 chunked 读取上限保护）；</li>
 *   <li>全局 API 单 IP 高频请求限流（返回 429 与 Retry-After）；</li>
 *   <li>基础安全响应头兜底。</li>
 * </ul></p>
 */
@Component
public class SecurityRateLimitFilter extends OncePerRequestFilter {

    private static final Duration ONE_MINUTE = Duration.ofMinutes(1);

    @Autowired
    private SecurityProperties securityProperties;

    @Autowired
    private ClientIpResolver clientIpResolver;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired(required = false)
    private SecurityAuditService securityAuditService;

    @Autowired
    private ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        applySecurityHeaders(response);
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = request.getRequestURI();
        if (path == null) {
            path = "";
        }

        // 1. URL 长度拦截
        int maxUrlLen = Math.max(512, securityProperties.getMaxUrlLength());
        String query = request.getQueryString();
        int totalUrlLen = path.length() + (query == null ? 0 : query.length() + 1);
        if (totalUrlLen > maxUrlLen) {
            writeError(response, HttpStatus.URI_TOO_LONG, "请求地址过长", 0);
            return;
        }

        // 2. 健康检查与静态资源不做全局限流阻断
        if (!path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = clientIpResolver.resolve(request);

        // 3. 全局 API 单 IP 每分钟突发限流（ZSET 滑动窗口）
        if (securityProperties.getRateLimit().isEnabled()) {
            int maxPerMin = securityProperties.getRateLimit().getGlobalApiIpPerMinute();
            BatchRateLimitDecision decision = rateLimitService.tryAcquireAll(
                    java.util.List.of(new QuotaSpec(
                            "rl:api:sw:ip:m:" + clientIp, maxPerMin, ONE_MINUTE, "api_ip_min", QuotaMode.SLIDING_ZSET)),
                    false);
            if (!decision.allowed()) {
                if (securityAuditService != null) {
                    securityAuditService.recordEvent(
                            SecurityAuditService.EVENT_RATE_LIMITED,
                            clientIp,
                            path,
                            null,
                            false,
                            "GLOBAL_API_IP_LIMIT"
                    );
                }
                writeError(response, HttpStatus.TOO_MANY_REQUESTS,
                        "请求过于频繁，请稍后再试", decision.retryAfterSeconds());
                return;
            }
        }

        // 4. 非 multipart 写请求限制请求体大小，防止超大 JSON DoS
        String method = request.getMethod();
        String contentType = request.getContentType();
        boolean isMultipart = contentType != null && contentType.toLowerCase().startsWith("multipart/");
        boolean hasBodyMethod = "POST".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method);

        if (hasBodyMethod && !isMultipart) {
            int maxBytes = Math.max(4096, securityProperties.getMaxJsonBodyBytes());
            long declaredLen = request.getContentLengthLong();
            if (declaredLen > maxBytes) {
                writeError(response, HttpStatus.PAYLOAD_TOO_LARGE, "请求体大小超出限制", 0);
                return;
            }
            byte[] cachedBody;
            try {
                cachedBody = readBoundedBytes(request.getInputStream(), maxBytes);
            } catch (PayloadTooLargeException e) {
                writeError(response, HttpStatus.PAYLOAD_TOO_LARGE, "请求体大小超出限制", 0);
                return;
            }
            filterChain.doFilter(new CachedBodyHttpServletRequest(request, cachedBody), response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static void applySecurityHeaders(HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        response.setHeader("Permissions-Policy", "geolocation=(), microphone=(), camera=()");
    }

    private void writeError(HttpServletResponse response, HttpStatus status, String message, long retryAfter)
            throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (status == HttpStatus.TOO_MANY_REQUESTS) {
            long effectiveRetry = Math.max(1L, retryAfter);
            response.setHeader("Retry-After", String.valueOf(effectiveRetry));
            objectMapper.writeValue(response.getWriter(), RateLimitResponseHelper.buildRateLimitedBody(message, effectiveRetry));
            return;
        }
        if (retryAfter > 0) {
            response.setHeader("Retry-After", String.valueOf(retryAfter));
        }
        Map<String, Object> body = retryAfter > 0
                ? Map.of("error", message, "retryAfter", retryAfter)
                : Map.of("error", message);
        objectMapper.writeValue(response.getWriter(), body);
    }

    private static byte[] readBoundedBytes(InputStream is, int maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int total = 0;
        int n;
        while ((n = is.read(chunk)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new PayloadTooLargeException();
            }
            buffer.write(chunk, 0, n);
        }
        return buffer.toByteArray();
    }

    private static final class PayloadTooLargeException extends RuntimeException {
    }

    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyHttpServletRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                }

                @Override
                public int read() {
                    return bais.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
