package com.springboot.vaccineappointmentsystem.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.config.JwtTokenProvider;
import com.springboot.vaccineappointmentsystem.controller.AuthController;
import com.springboot.vaccineappointmentsystem.controller.UserController;
import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.exception.GlobalExceptionHandler;
import com.springboot.vaccineappointmentsystem.repository.SecurityAuditLogRepository;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService.VerificationPurpose;
import com.springboot.vaccineappointmentsystem.service.FileStorageService;
import com.springboot.vaccineappointmentsystem.service.LoginAttemptService;
import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.mail.EmailMessage;
import com.springboot.vaccineappointmentsystem.service.mail.EmailProvider;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider;
import com.springboot.vaccineappointmentsystem.service.security.MailRedisKeyService;
import com.springboot.vaccineappointmentsystem.service.security.MailSecurityUnavailableException;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.BatchRateLimitDecision;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaMode;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaSpec;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.ses.v20201002.SesClient;
import com.tencentcloudapi.ses.v20201002.models.SendEmailRequest;
import com.tencentcloudapi.ses.v20201002.models.SendEmailResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Constructor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Phase 1 邮件安全核心改造专项测试：
 * <ul>
 *   <li>Redis 原子多维限流 Lua 脚本与无部分扣减保证；</li>
 *   <li>分布式发送锁（SET NX PX + UUID Lua 校验释放）与 20 并发发送保护；</li>
 *   <li>请求尝试额度与实际 SES 发送额度分离（discard 不退回请求与 SES 额度）；</li>
 *   <li>Redis 故障 fail-closed（返回 503，绝不调用 MailService/SES，非邮件功能不受影响，恢复后自动恢复）。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MailSecurityHardeningTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final AtomicInteger SEQ = new AtomicInteger(500);
    private static final String RUN_TAG = Long.toString(System.currentTimeMillis() % 1_000_000L);

    @Autowired
    private MockMvc fullStackMockMvc;

    @Autowired
    private RateLimitService springRateLimitService;

    @Autowired
    private EmailVerificationService springEmailVerificationService;

    @Autowired
    private MailRedisKeyService springMailRedisKeyService;

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Autowired
    private SysUserRepository sysUserRepository;

    @Autowired
    private SecurityAuditLogRepository auditLogRepository;

    private final List<String> tempRedisKeys = Collections.synchronizedList(new ArrayList<>());
    private final List<String> tempEmails = Collections.synchronizedList(new ArrayList<>());
    private final List<String> tempUsernames = Collections.synchronizedList(new ArrayList<>());

    @AfterEach
    void cleanUp() {
        for (String uname : tempUsernames) {
            sysUserRepository.findByUsernameIgnoreCase(uname).ifPresent(sysUserRepository::delete);
        }
        tempUsernames.clear();
        if (redisTemplate != null && isRedisReachable()) {
            try {
                if (!tempRedisKeys.isEmpty()) {
                    redisTemplate.delete(tempRedisKeys);
                }
                for (String email : tempEmails) {
                    String token = springMailRedisKeyService.deriveEmailToken(email);
                    Set<String> hKeys = redisTemplate.keys("*" + token + "*");
                    if (hKeys != null && !hKeys.isEmpty()) {
                        redisTemplate.delete(hKeys);
                    }
                }
                for (String pattern : List.of("rl:mail:*", "lock:mail:*", "auth:email_code*", "cb:mail:*")) {
                    Set<String> keys = redisTemplate.keys(pattern);
                    if (keys != null && !keys.isEmpty()) {
                        for (String k : keys) {
                            if (k.contains("hardening") || k.contains("198.51.100.")
                                    || k.startsWith("rl:mail:ses:")
                                    || k.startsWith("rl:mail:global:")
                                    || k.startsWith("rl:mail:sw:ses:")
                                    || k.startsWith("rl:mail:sw:global:")) {
                                redisTemplate.delete(k);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        tempRedisKeys.clear();
        tempEmails.clear();
    }

    // ── 1 & 12. 同一邮箱 20 并发发送请求 + 每周期仅生成 1 个有效验证码 ──

    @Test
    void allowsOnlyOneOfTwentyConcurrentRequestsToCallSesAndGeneratesSingleValidCode() throws Exception {
        String id = RUN_TAG + "_" + SEQ.incrementAndGet();
        String email = "hardening_conc_" + id + "@qq.com";
        String ip = "198.51.100." + (100 + (SEQ.get() % 100));

        SesClient sesClient = mock(SesClient.class);
        AtomicInteger sesCalls = new AtomicInteger(0);
        AtomicReference<String> sentCode = new AtomicReference<>();
        when(sesClient.SendEmail(any(SendEmailRequest.class))).thenAnswer(inv -> {
            sesCalls.incrementAndGet();
            SendEmailRequest req = inv.getArgument(0);
            String code = OBJECT_MAPPER.readTree(req.getTemplate().getTemplateData()).path("code").asText();
            sentCode.set(code);
            // 模拟真实 SES 网络耗时，确保 20 个并发线程在发送窗口内充分重叠竞争
            Thread.sleep(120);
            SendEmailResponse resp = new SendEmailResponse();
            resp.setMessageId("msg-conc-" + id);
            resp.setRequestId("req-conc-" + id);
            return resp;
        });

        Harness harness = buildControllerHarness(sesClient, false);
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return harness.mockMvc.perform(post("/api/auth/email-code")
                                .with(req -> {
                                    req.setRemoteAddr(ip);
                                    return req;
                                })
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\":\"" + email + "\",\"purpose\":\"REGISTER\"}"))
                        .andReturn();
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int okCount = 0;
        int tooManyCount = 0;
        for (Future<MvcResult> f : futures) {
            MvcResult res = f.get(15, TimeUnit.SECONDS);
            int status = res.getResponse().getStatus();
            if (status == 200) {
                okCount++;
            } else if (status == 429) {
                tooManyCount++;
                assertNotNull(res.getResponse().getHeader("Retry-After"), "429 响应必须携带 Retry-After");
            } else {
                fail("Unexpected status: " + status + " body=" + res.getResponse().getContentAsString());
            }
        }
        pool.shutdownNow();

        assertEquals(1, okCount, "20 并发中只允许 1 个请求成功发送");
        assertEquals(19, tooManyCount, "其余 19 个并发请求必须返回 429");
        assertEquals(1, sesCalls.get(), "腾讯云 SES 只允许被调用 1 次");
        assertNotNull(sentCode.get());
        assertTrue(sentCode.get().matches("\\d{6}"));

        // 唯一生成的验证码可通过注册消费一次，不可重复消费
        when(harness.userRepo.existsByUsernameIgnoreCase(anyString())).thenReturn(false);
        when(harness.userRepo.existsByEmailIgnoreCase(anyString())).thenReturn(false);
        when(harness.userRepo.existsByPhone(anyString())).thenReturn(false);
        when(harness.userRepo.save(any(SysUser.class))).thenAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(99L);
            return u;
        });

        harness.mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(Map.of(
                                "username", "conc_user_" + id,
                                "email", email,
                                "emailCode", sentCode.get(),
                                "password", "Pass@12345",
                                "confirmPassword", "Pass@12345"
                        ))))
                .andExpect(status().isOk());

        // 若使用真实 Redis，同时在真实 Redis + Lua + HMAC Key 下再验证 20 并发锁与单码生成
        if (isRedisReachable()) {
            String redisEmail = "hardening_redis_conc_" + id + "@qq.com";
            tempEmails.add(redisEmail);
            String lockKey = springMailRedisKeyService.buildSendLockKey(redisEmail);
            String cdKey = springMailRedisKeyService.buildEmailCooldownKey(redisEmail);
            String hKey = springMailRedisKeyService.buildEmailHourKey(redisEmail);
            String dKey = springMailRedisKeyService.buildEmailDayKey(redisEmail);
            String codeKey = springMailRedisKeyService.buildVerificationCodeKey("REGISTER", redisEmail);
            tempRedisKeys.addAll(List.of(lockKey, cdKey, hKey, dKey, codeKey));

            // 确认 Redis Key 均不包含原始邮箱明文 PII
            for (String key : List.of(lockKey, cdKey, hKey, dKey, codeKey)) {
                assertFalse(key.contains("hardening_redis_conc_"), "Redis Key 不得暴露明文邮箱: " + key);
            }

            ExecutorService redisPool = Executors.newFixedThreadPool(threads);
            CountDownLatch rReady = new CountDownLatch(threads);
            CountDownLatch rStart = new CountDownLatch(1);
            AtomicInteger acquiredCount = new AtomicInteger(0);
            List<Future<Boolean>> lockFutures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                lockFutures.add(redisPool.submit(() -> {
                    rReady.countDown();
                    rStart.await(5, TimeUnit.SECONDS);
                    String token = springEmailVerificationService.tryAcquireSendLock(redisEmail);
                    if (token == null) {
                        return false;
                    }
                    try {
                        acquiredCount.incrementAndGet();
                        var res = springEmailVerificationService.createCode(
                                VerificationPurpose.REGISTER, redisEmail, ip, null);
                        assertTrue(res.success());
                        Thread.sleep(60);
                        return true;
                    } finally {
                        springEmailVerificationService.releaseSendLock(redisEmail, token);
                    }
                }));
            }
            assertTrue(rReady.await(5, TimeUnit.SECONDS));
            rStart.countDown();
            for (Future<Boolean> lf : lockFutures) {
                lf.get(15, TimeUnit.SECONDS);
            }
            redisPool.shutdownNow();
            assertEquals(1, acquiredCount.get(), "真实 Redis 下 20 并发仅 1 个线程应成功获取锁并生成验证码");
            assertEquals("1", redisTemplate.opsForValue().get(cdKey));
            assertEquals(1L, springRateLimitService.getCount(hKey, true));
            assertEquals(1L, springRateLimitService.getCount(dKey, true));
        }
    }

    // ── 2. 不同 purpose 切换绕过冷却测试 ──

    @Test
    void shares60SecondCooldownAcrossDifferentPurposes() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        String email = "hardening_purpose_" + id + "@qq.com";
        String ip = "198.51.100." + (100 + (SEQ.get() % 100));

        SesClient sesClient = mockOkSesClient();
        Harness harness = buildControllerHarness(sesClient, false);

        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"purpose\":\"REGISTER\"}"))
                .andExpect(status().isOk());

        // 切换为 PASSWORD_RESET / EMAIL_BIND / PHONE_CHANGE 均必须被 60s 冷却拦截
        for (String purpose : List.of("PASSWORD_RESET", "EMAIL_BIND", "PHONE_CHANGE")) {
            harness.mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\",\"purpose\":\"" + purpose + "\"}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().exists("Retry-After"))
                    .andExpect(jsonPath("$.retryAfter").isNumber());
        }
        verify(sesClient, times(1)).SendEmail(any(SendEmailRequest.class));
    }

    // ── 3 & 4. 两线程同时竞争同一邮箱锁 + 非锁持有者尝试释放锁 ──

    @Test
    void enforcesExclusiveLockContentionAndOwnerUuidVerificationOnRelease() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        String lockKey = "lock:mail:send:hardening_lock_" + id + "@qq.com";
        boolean useRealRedis = isRedisReachable();
        RateLimitService limiter = useRealRedis ? springRateLimitService : new RateLimitService();
        boolean failClosed = useRealRedis;
        if (useRealRedis) {
            tempRedisKeys.add(lockKey);
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<String> tokens = Collections.synchronizedList(new ArrayList<>());

        Future<String> f1 = pool.submit(() -> {
            String t = "owner-1-" + id;
            ready.countDown();
            start.await(3, TimeUnit.SECONDS);
            return limiter.tryAcquireLock(lockKey, t, Duration.ofSeconds(20), failClosed) ? t : null;
        });
        Future<String> f2 = pool.submit(() -> {
            String t = "owner-2-" + id;
            ready.countDown();
            start.await(3, TimeUnit.SECONDS);
            return limiter.tryAcquireLock(lockKey, t, Duration.ofSeconds(20), failClosed) ? t : null;
        });

        assertTrue(ready.await(3, TimeUnit.SECONDS));
        start.countDown();
        String t1 = f1.get(5, TimeUnit.SECONDS);
        String t2 = f2.get(5, TimeUnit.SECONDS);
        pool.shutdownNow();

        if (t1 != null) tokens.add(t1);
        if (t2 != null) tokens.add(t2);
        assertEquals(1, tokens.size(), "两个竞争线程有且只有 1 个可以拿到锁");
        String winnerToken = tokens.get(0);

        // 非锁持有者尝试释放锁必须返回 false，且锁仍然有效
        assertFalse(limiter.releaseLock(lockKey, "non-owner-uuid-999", failClosed));
        assertFalse(limiter.tryAcquireLock(lockKey, "intruder-uuid", Duration.ofSeconds(20), failClosed));

        // 真正持有者释放锁后才可再次获取
        assertTrue(limiter.releaseLock(lockKey, winnerToken, failClosed));
        assertTrue(limiter.tryAcquireLock(lockKey, "next-owner-uuid", Duration.ofSeconds(20), failClosed));
        assertTrue(limiter.releaseLock(lockKey, "next-owner-uuid", failClosed));
    }

    // ── 5. SES 发送失败后限流额度仍然有效 ──

    @Test
    void keepsRequestAndSesQuotasConsumedAfterSesDeliveryFailure() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        String ip = "198.51.100." + (100 + (SEQ.get() % 100));

        SesClient sesClient = mock(SesClient.class);
        when(sesClient.SendEmail(any(SendEmailRequest.class)))
                .thenThrow(new TencentCloudSDKException("Timeout", "req-fail-1", "SocketTimeout"))
                .thenThrow(new TencentCloudSDKException("Timeout", "req-fail-2", "SocketTimeout"));

        Harness harness = buildControllerHarness(sesClient, false);
        ReflectionTestUtils.setField(harness.verificationService, "resendIntervalSeconds", 0L);
        ReflectionTestUtils.setField(harness.mailService, "globalMaxSendsPerMinute", 2);
        ReflectionTestUtils.setField(harness.mailService, "circuitBreakerFailureThreshold", 10);

        // 连续 2 次失败（返回 503，默认 IP 分钟上限为 2），配额绝不退回
        for (int i = 1; i <= 2; i++) {
            harness.mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"fail_" + i + "_" + id + "@qq.com\"}"))
                    .andExpect(status().isServiceUnavailable());
        }

        // 第 3 次请求必须被 429 拦截，且不会再调用 SES
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"fail_3_" + id + "@qq.com\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        verify(sesClient, times(2)).SendEmail(any(SendEmailRequest.class));
        assertEquals(2L, harness.rateLimitService.getCount("rl:mail:sw:ip:m:" + ip));
        assertEquals(2L, harness.rateLimitService.getCount("rl:mail:sw:ses:global:m"));
    }

    // ── 6. INVALID_ADDRESS 不能绕过限制 ──

    @Test
    void preventsInvalidAddressFromBypassingIpAndGlobalLimits() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        String ip = "198.51.100." + (100 + (SEQ.get() % 100));

        SesClient sesClient = mock(SesClient.class);
        when(sesClient.SendEmail(any(SendEmailRequest.class)))
                .thenThrow(new TencentCloudSDKException(
                        "Illegal email", "req-invalid", "InvalidParameterValue.IllegalEmail"));

        Harness harness = buildControllerHarness(sesClient, false);
        ReflectionTestUtils.setField(harness.verificationService, "resendIntervalSeconds", 0L);

        // 前 2 次触发 SES INVALID_ADDRESS 返回 400（默认 IP 分钟上限为 2），配额不退回
        for (int i = 1; i <= 2; i++) {
            harness.mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"bad_ses_" + i + "_" + id + "@example.invalid\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("INVALID_ADDRESS"));
        }

        // 第 3 次必须被 IP 限流 429 拦截，无法无限调用 SES
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"bad_ses_3_" + id + "@example.invalid\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        verify(sesClient, times(2)).SendEmail(any(SendEmailRequest.class));
    }

    // ── 7. PASSWORD_RESET 不存在账号仍消耗请求防滥用额度，但不虚构实际 SES 发送次数 ──

    @Test
    void passwordResetForNonexistentAccountConsumesRequestQuotaWithoutFakeSesSendCount() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        String ip = "198.51.100." + (100 + (SEQ.get() % 100));
        String ghost1 = "ghost1_" + id + "@qq.com";
        String ghost2 = "ghost2_" + id + "@qq.com";
        String ghost3 = "ghost3_" + id + "@qq.com";

        SesClient sesClient = mockOkSesClient();
        Harness harness = buildControllerHarness(sesClient, false);
        when(harness.userRepo.findByEmailIgnoreCase(anyString())).thenReturn(Optional.empty());

        // 1. 不存在账号第 1 次重置返回统一提示（保护隐私），且未调用 SES
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ghost1 + "\",\"purpose\":\"PASSWORD_RESET\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("如果该邮箱已绑定有效账号，验证码已发送至邮箱"));

        // 2. 同邮箱 60s 内第 2 次必须返回 429（避免通过冷却缺失反推账号不存在）
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ghost1 + "\",\"purpose\":\"PASSWORD_RESET\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        // 3. 更换不存在邮箱消耗第 2 个 IP 配额，第 3 个不同不存在邮箱必须被 IP 限流 429 拦截
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ghost2 + "\",\"purpose\":\"PASSWORD_RESET\"}"))
                .andExpect(status().isOk());

        harness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + ghost3 + "\",\"purpose\":\"PASSWORD_RESET\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        // 未实际调用 SES，因此真实 SES 计数必须为 0，且不可用任何猜码完成密码重置
        verifyNoInteractions(sesClient);
        assertEquals(2L, harness.rateLimitService.getCount("rl:mail:sw:ip:m:" + ip));
        assertEquals(0L, harness.rateLimitService.getCount("rl:mail:sw:ses:global:m"));
        assertFalse(harness.verificationService.verifyAndConsume(
                VerificationPurpose.PASSWORD_RESET, ghost1, "123456", ip).success());
    }

    // ── 8, 9, 10. Redis 故障 fail-closed 返回 503、绝不调用 MailService/SES、恢复后正常发送，且普通疫苗查询不受影响 ──

    @Test
    @SuppressWarnings("unchecked")
    void failsClosedWith503WhenRedisIsDownNeverCallsSesAndRecoversWhenRedisReturns() throws Exception {
        AtomicBoolean redisDown = new AtomicBoolean(true);
        ValueOperations<String, String> flakyValueOps = mock(ValueOperations.class);
        when(flakyValueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            if (redisDown.get()) throw new RedisConnectionFailureException("Redis connection lost");
            return Boolean.TRUE;
        });
        doAnswer(inv -> {
            if (redisDown.get()) throw new RedisConnectionFailureException("Redis connection lost");
            return null;
        }).when(flakyValueOps).set(anyString(), anyString(), any(Duration.class));
        when(flakyValueOps.get(anyString())).thenAnswer(inv -> {
            if (redisDown.get()) throw new RedisConnectionFailureException("Redis connection lost");
            return null;
        });

        // 使用显式 StringRedisTemplate 子类精确拦截不同参数的 execute(RedisScript, List, Object...) 调用，避免 Mockito 变参匹配歧义
        StringRedisTemplate flakyRedis = new StringRedisTemplate() {
            @Override
            public ValueOperations<String, String> opsForValue() {
                return flakyValueOps;
            }

            @Override
            public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
                if (redisDown.get()) {
                    throw new RedisConnectionFailureException("Redis connection lost");
                }
                if (Long.class.equals(script.getResultType())) {
                    return (T) Long.valueOf(1L);
                }
                if (List.class.equals(script.getResultType())) {
                    return (T) List.of(1L, 0L, 0L, 0L);
                }
                return null;
            }

            @Override
            public Boolean delete(String key) {
                if (redisDown.get()) {
                    throw new RedisConnectionFailureException("Redis connection lost");
                }
                return Boolean.TRUE;
            }

            @Override
            public Long getExpire(String key, TimeUnit unit) {
                if (redisDown.get()) {
                    throw new RedisConnectionFailureException("Redis connection lost");
                }
                return -2L;
            }
        };

        SesClient sesClient = mockOkSesClient();
        Harness harness = buildControllerHarnessWithRedis(sesClient, flakyRedis, true);

        // 1. Redis 故障期间：发送验证码必须返回 503，绝不调用 MailService / SesClient
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"redis_down@qq.com\",\"purpose\":\"REGISTER\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("SERVICE_UNAVAILABLE"));
        verifyNoInteractions(sesClient);

        // 2. Redis 故障期间：注册 / 密码重置校验验证码状态同样 fail-closed 返回 503
        harness.mockMvc.perform(post("/api/users/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "redis_down_u",
                                  "email": "redis_down@qq.com",
                                  "emailCode": "123456",
                                  "password": "Pass@12345",
                                  "confirmPassword": "Pass@12345"
                                }
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("SERVICE_UNAVAILABLE"));

        harness.mockMvc.perform(post("/api/auth/password/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "redis_down@qq.com",
                                  "emailCode": "123456",
                                  "newPassword": "NewPass@12345",
                                  "confirmPassword": "NewPass@12345"
                                }
                                """))
                .andExpect(status().isServiceUnavailable());

        // 3. 即便直接调用 MailService，Redis 不可用时也必须在进入 SES 前 fail-closed 拒绝
        assertThrows(MailSecurityUnavailableException.class, () ->
                harness.mailService.sendVerificationCode(
                        VerificationPurpose.REGISTER, "direct_down@qq.com", "123456", 600, "10.0.0.1"));
        verifyNoInteractions(sesClient);

        // 4. 普通非邮件接口（疫苗列表查询）在全栈中保持正常 200，不受邮件安全 fail-closed 影响
        fullStackMockMvc.perform(get("/api/vaccines/available"))
                .andExpect(status().isOk());

        // 5. Redis 恢复后自动恢复邮件发送能力
        redisDown.set(false);
        harness.mockMvc.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"redis_recovered@qq.com\",\"purpose\":\"REGISTER\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("验证码已发送"));
        verify(sesClient, times(1)).SendEmail(any(SendEmailRequest.class));
    }

    // ── 11. 多维限流并发原子性（任一维度超限整体拒绝，零部分扣减） ──

    @Test
    void enforcesAtomicMultiDimensionalQuotasWithoutPartialDeduction() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        boolean useRealRedis = isRedisReachable();
        RateLimitService limiter = useRealRedis ? springRateLimitService : new RateLimitService();
        boolean failClosed = useRealRedis;

        String emailCdKey = "rl:mail:email:cd:atomic_" + id + "@qq.com";
        String emailHourKey = "rl:mail:email:h:atomic_" + id + "@qq.com";
        String ipMinKey = "rl:mail:ip:m:198.51.100.250_" + id;
        String exhaustedGlobalKey = "rl:mail:global:test_cap_" + id;
        if (useRealRedis) {
            tempRedisKeys.addAll(List.of(emailCdKey, emailHourKey, ipMinKey, exhaustedGlobalKey));
        }

        // 先耗尽 global 测试键（上限 1）
        BatchRateLimitDecision first = limiter.tryAcquireAll(
                List.of(new QuotaSpec(exhaustedGlobalKey, 1, Duration.ofMinutes(1), "global_minute")),
                failClosed);
        assertTrue(first.allowed());

        // 组合多维度检查：前 3 个维度均未触发上限，但第 4 个维度已满 -> 必须整体拒绝且前 3 个维度保持为 0
        BatchRateLimitDecision rejected = limiter.tryAcquireAll(List.of(
                new QuotaSpec(emailCdKey, 1, Duration.ofSeconds(60), "email_cooldown", QuotaMode.COOLDOWN_NX),
                new QuotaSpec(emailHourKey, 5, Duration.ofHours(1), "email_hour", QuotaMode.SLIDING_ZSET),
                new QuotaSpec(ipMinKey, 2, Duration.ofMinutes(1), "ip_minute", QuotaMode.SLIDING_ZSET),
                new QuotaSpec(exhaustedGlobalKey, 1, Duration.ofMinutes(1), "global_minute", QuotaMode.SLIDING_ZSET)
        ), failClosed);

        assertFalse(rejected.allowed());
        assertEquals("global_minute", rejected.rejectedLabel());
        assertEquals(0L, limiter.getCount(emailCdKey, failClosed), "冷却键不得被部分递增");
        assertEquals(0L, limiter.getCount(emailHourKey, failClosed), "邮箱小时计数不得被部分递增");
        assertEquals(0L, limiter.getCount(ipMinKey, failClosed), "IP 分钟计数不得被部分递增");

        // 并发原子性：10 个线程同时竞争配额为 2 的多维组，最终计数必须严格等于 2
        String concKeyA = "rl:mail:test:concA:" + id;
        String concKeyB = "rl:mail:test:concB:" + id;
        if (useRealRedis) {
            tempRedisKeys.addAll(List.of(concKeyA, concKeyB));
        }
        int n = 10;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger passCount = new AtomicInteger(0);
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            fs.add(pool.submit(() -> {
                ready.countDown();
                start.await(3, TimeUnit.SECONDS);
                BatchRateLimitDecision d = limiter.tryAcquireAll(List.of(
                        new QuotaSpec(concKeyA, 2, Duration.ofMinutes(1), "kA"),
                        new QuotaSpec(concKeyB, 5, Duration.ofMinutes(1), "kB")
                ), failClosed);
                if (d.allowed()) {
                    passCount.incrementAndGet();
                }
                return null;
            }));
        }
        assertTrue(ready.await(3, TimeUnit.SECONDS));
        start.countDown();
        for (Future<?> f : fs) {
            f.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();

        assertEquals(2, passCount.get());
        assertEquals(2L, limiter.getCount(concKeyA, failClosed));
        assertEquals(2L, limiter.getCount(concKeyB, failClosed));
    }

    // ── 13. IP 2/1m、5/10m、10/1h 收敛阈值 + 固定窗口边界突发对比 + ZSET 滑动窗口过期测试 ──

    @Test
    void enforcesConvergedIpLimitsPreventsBoundaryBurstAndExpiresOldZsetRecords() throws Exception {
        String id = RUN_TAG + "_" + SEQ.incrementAndGet();
        String ip = "198.51.100." + (10 + (SEQ.get() % 200));
        boolean useRealRedis = isRedisReachable();
        RateLimitService limiter = useRealRedis ? springRateLimitService : new RateLimitService();
        MutableClock testClock = new MutableClock(Instant.parse("2026-12-16T08:00:00Z"));
        limiter.setClock(testClock);

        EmailVerificationService svc = new EmailVerificationService();
        MailRedisKeyService keys = new MailRedisKeyService(
                "sliding-window-test-hmac-secret-0123456789abcdef0123456789abcdef", useRealRedis);
        ReflectionTestUtils.setField(svc, "rateLimitService", limiter);
        ReflectionTestUtils.setField(svc, "mailRedisKeyService", keys);
        ReflectionTestUtils.setField(svc, "redisTemplate", useRealRedis ? redisTemplate : null);
        ReflectionTestUtils.setField(svc, "resendIntervalSeconds", 60L);
        ReflectionTestUtils.setField(svc, "maxSendsPerIpPerMinute", 2);
        ReflectionTestUtils.setField(svc, "maxSendsPerIpPer10Minutes", 5);
        ReflectionTestUtils.setField(svc, "maxSendsPerIpPerHour", 10);
        ReflectionTestUtils.setField(svc, "globalMaxSendsPerMinute", 100);
        ReflectionTestUtils.setField(svc, "globalMaxSendsPerHour", 500);
        ReflectionTestUtils.setField(svc, "globalMaxSendsPerDay", 1000);
        ReflectionTestUtils.setField(svc, "failClosedOnRedisError", useRealRedis);

        if (useRealRedis) {
            tempRedisKeys.addAll(List.of(
                    "rl:mail:sw:ip:m:" + ip,
                    "rl:mail:sw:ip:10m:" + ip,
                    "rl:mail:sw:ip:h:" + ip,
                    "rl:mail:sw:global:m",
                    "rl:mail:sw:global:h",
                    "rl:mail:sw:global:d"
            ));
        }

        try {
            // A) 对比验证：FIXED_WINDOW 在分钟边界 (00:58/00:59 -> 01:01) 会放行第 3/4 次突发；
            //    SLIDING_ZSET 必须严格拒绝在 60 秒滑动窗内超过 2 次的跨界突发！
            String fixedKey = "rl:mail:test:fixed:" + id;
            String slidingKey = "rl:mail:sw:test:slide:" + id;
            if (useRealRedis) {
                tempRedisKeys.addAll(List.of(fixedKey, slidingKey));
            }
            testClock.set(Instant.parse("2026-12-16T08:00:58Z"));
            assertTrue(limiter.tryAcquireAll(List.of(new QuotaSpec(fixedKey, 2, Duration.ofMinutes(1), "fx", QuotaMode.FIXED_WINDOW)), useRealRedis).allowed());
            assertTrue(limiter.tryAcquireAll(List.of(new QuotaSpec(slidingKey, 2, Duration.ofMinutes(1), "sw", QuotaMode.SLIDING_ZSET)), useRealRedis).allowed());
            testClock.set(Instant.parse("2026-12-16T08:00:59Z"));
            assertTrue(limiter.tryAcquireAll(List.of(new QuotaSpec(fixedKey, 2, Duration.ofMinutes(1), "fx", QuotaMode.FIXED_WINDOW)), useRealRedis).allowed());
            assertTrue(limiter.tryAcquireAll(List.of(new QuotaSpec(slidingKey, 2, Duration.ofMinutes(1), "sw", QuotaMode.SLIDING_ZSET)), useRealRedis).allowed());

            // 前推到 08:01:01（仅过了 2-3 秒，但若用固定窗口 TTL 并模拟窗口重置则会放行）
            testClock.set(Instant.parse("2026-12-16T08:01:01Z"));
            BatchRateLimitDecision swBlocked = limiter.tryAcquireAll(
                    List.of(new QuotaSpec(slidingKey, 2, Duration.ofMinutes(1), "sw", QuotaMode.SLIDING_ZSET)),
                    useRealRedis);
            assertFalse(swBlocked.allowed(), "ZSET 滑动窗口跨越整点边界 3 秒内必须继续拦截第 3 次突发");
            assertEquals(57L, swBlocked.retryAfterSeconds(), "Retry-After 应精确等于最早记录(08:00:58)滑出60s窗口剩余秒数");

            // 推进到 08:01:58（08:00:58 记录恰好满 60 秒自动过期清理）
            testClock.set(Instant.parse("2026-12-16T08:01:58Z"));
            assertTrue(limiter.tryAcquireAll(
                    List.of(new QuotaSpec(slidingKey, 2, Duration.ofMinutes(1), "sw", QuotaMode.SLIDING_ZSET)),
                    useRealRedis).allowed(), "最早记录滑出 60 秒滑动窗口后应自动放行");
            assertEquals(2L, limiter.getSlidingWindowCount(slidingKey, Duration.ofMinutes(1), useRealRedis));

            // B) 完整验证 IP 三层收敛阈值：2/1m、5/10m、10/1h（使用默认配置 2/5/10）
            // 第 1 批（08:10:50，2 次成功，第 3 次触发 ip_minute）
            testClock.set(Instant.parse("2026-12-16T08:10:50Z"));
            for (int i = 1; i <= 2; i++) {
                String e = "sw_ip_" + i + "_" + id + "@qq.com";
                tempEmails.add(e);
                tempRedisKeys.addAll(List.of(keys.buildEmailCooldownKey(e), keys.buildEmailHourKey(e), keys.buildEmailDayKey(e)));
                var r = svc.createCode(VerificationPurpose.REGISTER, e, ip, null);
                assertTrue(r.success(), "i=" + i + " ip=" + ip + " rejected: " + r.message());
            }
            String eMinFail = "sw_ip_minfail_" + id + "@qq.com";
            tempEmails.add(eMinFail);
            assertFalse(svc.createCode(VerificationPurpose.REGISTER, eMinFail, ip, null).success());

            // 跨越 08:11:05（未满 60 秒滑动窗口，仍处于 2/1m 限制内！仅跨自然分钟不能绕过）
            testClock.set(Instant.parse("2026-12-16T08:11:05Z"));
            assertFalse(svc.createCode(VerificationPurpose.REGISTER, eMinFail, ip, null).success());

            // 到 08:11:51（超过 1 分钟滑动窗），第 3、4 次成功；第 5 次仍超 2/1m
            testClock.set(Instant.parse("2026-12-16T08:11:51Z"));
            for (int i = 3; i <= 4; i++) {
                String e = "sw_ip_" + i + "_" + id + "@qq.com";
                tempEmails.add(e);
                assertTrue(svc.createCode(VerificationPurpose.REGISTER, e, ip, null).success());
            }

            // 到 08:13:00，第 5 次成功，同 10 分钟内第 6 次触发 ip_10min 拒绝
            testClock.set(Instant.parse("2026-12-16T08:13:00Z"));
            String e5 = "sw_ip_5_" + id + "@qq.com";
            tempEmails.add(e5);
            assertTrue(svc.createCode(VerificationPurpose.REGISTER, e5, ip, null).success());
            String e6 = "sw_ip_6_" + id + "@qq.com";
            tempEmails.add(e6);
            assertFalse(svc.createCode(VerificationPurpose.REGISTER, e6, ip, null).success(), "10 分钟内第 6 次必须拒绝");

            // 到 08:21:00（第 1 批 2 次已滑出 10 分钟窗，还剩 3 次在 10m 窗内，故 08:21..08:28 共放行第 6..10 次）
            for (int i = 6; i <= 10; i++) {
                testClock.set(Instant.parse("2026-12-16T08:21:00Z").plusSeconds((i - 6) * 180L));
                String e = "sw_ip_" + i + "_" + id + "@qq.com";
                tempEmails.add(e);
                assertTrue(svc.createCode(VerificationPurpose.REGISTER, e, ip, null).success(), "第 " + i + " 次应在 1 小时 10 次配额内放行");
            }
            // 到 08:40:00（1m 与 10m 窗全空，但 1h 内已满 10 次）-> 第 11 次触发 ip_hour 拒绝
            testClock.set(Instant.parse("2026-12-16T08:40:00Z"));
            String e11 = "sw_ip_11_" + id + "@qq.com";
            tempEmails.add(e11);
            assertFalse(svc.createCode(VerificationPurpose.REGISTER, e11, ip, null).success(), "1 小时内第 11 次必须拒绝");

            // 到 09:10:51（最早 2 次已滑出 1 小时窗口）-> 再次恢复可发送
            testClock.set(Instant.parse("2026-12-16T09:10:51Z"));
            assertTrue(svc.createCode(VerificationPurpose.REGISTER, e11, ip, null).success());
        } finally {
            limiter.setClock(Clock.systemUTC());
        }
    }

    // ── 14. 锁 TTL 到期抢占、首线程恢复释放返回 false、非持有者不得误删、以及无明文告警日志 ──

    @Test
    void handlesExpiredLockPreemptionAndLogsRedactedWarningOnLateRelease() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        String email = "hardening_expire_" + id + "@qq.com";
        tempEmails.add(email);
        boolean useRealRedis = isRedisReachable();
        RateLimitService limiter = useRealRedis ? springRateLimitService : new RateLimitService();
        MailRedisKeyService keys = new MailRedisKeyService(
                "lock-expire-test-hmac-secret-0123456789abcdef0123456789abcdef", useRealRedis);
        String lockKey = keys.buildSendLockKey(email);
        if (useRealRedis) {
            tempRedisKeys.add(lockKey);
        }

        // 1. 线程 A 获取 1 秒短 TTL 锁，并模拟超时未释放直至 TTL 到期
        String ownerA = "owner-A-" + id;
        assertTrue(limiter.tryAcquireLock(lockKey, ownerA, Duration.ofSeconds(1), useRealRedis));
        Thread.sleep(1150L);

        // 2. 锁已过期，线程 B 成功抢占并持有新 UUID ownerB
        String ownerB = "owner-B-" + id;
        assertTrue(limiter.tryAcquireLock(lockKey, ownerB, Duration.ofSeconds(15), useRealRedis),
                "锁 TTL 到期后第二个线程应能成功重新抢锁");

        // 3. 线程 A 恢复并尝试释放锁：必须返回 false 且绝不可删除线程 B 的锁
        assertFalse(limiter.releaseLock(lockKey, ownerA, useRealRedis),
                "锁过期后首线程恢复释放必须返回 false");
        assertFalse(limiter.tryAcquireLock(lockKey, "owner-C-" + id, Duration.ofSeconds(15), useRealRedis),
                "线程 B 的新锁不得被线程 A 误删");

        // 真正持有者 B 可正常释放
        assertTrue(limiter.releaseLock(lockKey, ownerB, useRealRedis));

        // 4. 验证 AuthController 在 releaseSendLock 返回 false 时记录结构化告警且绝不泄露明文邮箱
        Logger authLogger = (Logger) LoggerFactory.getLogger(AuthController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        authLogger.addAppender(appender);
        try {
            SesClient sesClient = mockOkSesClient();
            Harness base = buildControllerHarness(sesClient, false);
            EmailVerificationService spySvc = spy(base.verificationService);
            doReturn(false).when(spySvc).releaseSendLock(anyString(), anyString());
            AuthController ctrl = new AuthController();
            ReflectionTestUtils.setField(ctrl, "authenticationManager", mock(AuthenticationManager.class));
            ReflectionTestUtils.setField(ctrl, "jwtTokenProvider", mock(JwtTokenProvider.class));
            ReflectionTestUtils.setField(ctrl, "sysUserRepository", base.userRepo);
            ReflectionTestUtils.setField(ctrl, "loginAttemptService", mock(LoginAttemptService.class));
            ReflectionTestUtils.setField(ctrl, "emailVerificationService", spySvc);
            ReflectionTestUtils.setField(ctrl, "mailService", base.mailService);
            MockMvc mvc = MockMvcBuilders.standaloneSetup(ctrl).setControllerAdvice(new GlobalExceptionHandler()).build();

            String sensitiveEmail = "lock_alert_secret_" + id + "@qq.com";
            mvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr("198.51.100.77"); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + sensitiveEmail + "\"}"))
                    .andExpect(status().isOk());

            List<String> warnMsgs = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
            assertTrue(warnMsgs.stream().anyMatch(m -> m.contains("分布式锁释放未命中")),
                    "releaseSendLock 返回 false 时必须输出结构化告警日志");
            assertTrue(warnMsgs.stream().noneMatch(m -> m.contains(sensitiveEmail)),
                    "告警日志绝不得包含明文邮箱");
        } finally {
            authLogger.detachAppender(appender);
        }
    }

    // ── 15. 双 Spring Boot 实例共享真实 Redis 测试 ──

    @Test
    void enforcesSingleSesCallCrossInstanceCooldownAndCodePortabilityAcrossTwoInstances() throws Exception {
        if (!isRedisReachable()) {
            return; // 依赖真实共享 Redis 实例（TEST_REQUIRE_REDIS=true 环境下必执行）
        }
        String id = RUN_TAG + "_" + SEQ.incrementAndGet();
        String ipA = "198.51.100.181";
        String ipB = "198.51.100.182";
        tempRedisKeys.addAll(List.of(
                "rl:mail:sw:ip:m:" + ipA, "rl:mail:sw:ip:10m:" + ipA, "rl:mail:sw:ip:h:" + ipA,
                "rl:mail:sw:ip:m:" + ipB, "rl:mail:sw:ip:10m:" + ipB, "rl:mail:sw:ip:h:" + ipB
        ));

        SesClient sharedSes = mock(SesClient.class);
        AtomicInteger totalSesCalls = new AtomicInteger(0);
        AtomicReference<String> deliveredCode = new AtomicReference<>();
        when(sharedSes.SendEmail(any(SendEmailRequest.class))).thenAnswer(inv -> {
            totalSesCalls.incrementAndGet();
            SendEmailRequest req = inv.getArgument(0);
            deliveredCode.set(OBJECT_MAPPER.readTree(req.getTemplate().getTemplateData()).path("code").asText());
            Thread.sleep(100);
            SendEmailResponse resp = new SendEmailResponse();
            resp.setMessageId("msg-dual-" + id);
            resp.setRequestId("req-dual-" + id);
            return resp;
        });

        Harness instanceA = buildControllerHarnessWithRedis(sharedSes, redisTemplate, true);
        Harness instanceB = buildControllerHarnessWithRedis(sharedSes, redisTemplate, true);

        // 1. 20 并发请求平分到实例 A 与实例 B 同时发往同一个邮箱 -> 共享 Redis 下 SES 仅调用 1 次
        String sharedEmail = "dual_instance_conc_" + id + "@qq.com";
        tempEmails.add(sharedEmail);
        MailRedisKeyService dualKeySvc = (MailRedisKeyService) ReflectionTestUtils.getField(
                instanceA.verificationService, "mailRedisKeyService");
        if (dualKeySvc != null) {
            tempRedisKeys.addAll(List.of(
                    dualKeySvc.buildSendLockKey(sharedEmail),
                    dualKeySvc.buildEmailCooldownKey(sharedEmail),
                    dualKeySvc.buildEmailHourKey(sharedEmail),
                    dualKeySvc.buildEmailDayKey(sharedEmail),
                    dualKeySvc.buildVerificationCodeKey("REGISTER", sharedEmail)
            ));
        }
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Harness targetInstance = (i % 2 == 0) ? instanceA : instanceB;
            String reqIp = (i % 2 == 0) ? ipA : ipB;
            statuses.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return targetInstance.mockMvc.perform(post("/api/auth/email-code")
                                .with(req -> { req.setRemoteAddr(reqIp); return req; })
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\":\"" + sharedEmail + "\"}"))
                        .andReturn().getResponse().getStatus();
            }));
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        int ok = 0, limited = 0;
        List<String> non200Details = new ArrayList<>();
        for (Future<Integer> f : statuses) {
            int s = f.get(15, TimeUnit.SECONDS);
            if (s == 200) ok++;
            else {
                if (s == 429) limited++;
                non200Details.add(String.valueOf(s));
            }
        }
        pool.shutdownNow();
        assertEquals(1, ok, "non-200 statuses=" + non200Details);
        assertEquals(19, limited);
        assertEquals(1, totalSesCalls.get(), "双实例并发请求同邮箱全局仅允许调用 1 次 SES");

        // 2. 实例 A 冷却后，立即在实例 B 换用 PASSWORD_RESET 请求同一邮箱 -> 同样被共享 60s 冷却拦截
        instanceB.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ipB); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + sharedEmail + "\",\"purpose\":\"PASSWORD_RESET\"}"))
                .andExpect(status().isTooManyRequests());

        // 3. 实例 A 发出的验证码，在实例 B 注册接口上成功一次消费并失效
        when(instanceB.userRepo.existsByUsernameIgnoreCase(anyString())).thenReturn(false);
        when(instanceB.userRepo.existsByEmailIgnoreCase(anyString())).thenReturn(false);
        when(instanceB.userRepo.existsByPhone(anyString())).thenReturn(false);
        when(instanceB.userRepo.save(any(SysUser.class))).thenAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(202L);
            return u;
        });
        instanceB.mockMvc.perform(post("/api/users/register")
                        .with(req -> { req.setRemoteAddr(ipB); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(OBJECT_MAPPER.writeValueAsString(Map.of(
                                "username", "dual_user_" + id,
                                "email", sharedEmail,
                                "emailCode", deliveredCode.get(),
                                "password", "Pass@12345",
                                "confirmPassword", "Pass@12345"
                        ))))
                .andExpect(status().isOk());
    }

    // ── 16. HMAC 稳定唯一性、Redis/日志零邮箱明文、以及生产/运行时密钥缺失 fail-closed 保护 ──

    @Test
    void enforcesHmacKeyPrivacyLogRedactionAndMissingSecretProtection() throws Exception {
        String id = String.valueOf(SEQ.incrementAndGet());
        MailRedisKeyService ks = new MailRedisKeyService(
                "dedicated-hmac-secret-for-privacy-test-0123456789abcdef0123456789", true);

        // 1. 规范化一致（大小写与空格）产生相同不可逆标识；不同邮箱不同标识
        String emailRaw = "  Alice.Privacy_" + id + "@QQ.com ";
        String emailNorm = "alice.privacy_" + id + "@qq.com";
        String otherEmail = "bob.privacy_" + id + "@qq.com";
        String token1 = ks.deriveEmailToken(emailRaw);
        String token2 = ks.deriveEmailToken(emailNorm);
        String tokenOther = ks.deriveEmailToken(otherEmail);
        assertEquals(token1, token2);
        assertEquals(64, token1.length());
        assertNotEquals(token1, tokenOther);
        assertFalse(ks.buildSendLockKey(emailNorm).contains(emailNorm));
        assertFalse(ks.buildEmailCooldownKey(emailNorm).contains(emailNorm));
        assertFalse(ks.buildEmailHourKey(emailNorm).contains(emailNorm));
        assertFalse(ks.buildEmailDayKey(emailNorm).contains(emailNorm));
        assertFalse(ks.buildVerificationCodeKey("REGISTER", emailNorm).contains(emailNorm));
        assertFalse(ks.buildVerificationFailKey("REGISTER", emailNorm).contains(emailNorm));

        // 2. 生产环境缺失/过弱/测试前缀/与 JWT_SECRET 共用 HMAC 密钥 -> 启动阶段直接拒绝，绝不自动生成临时密钥
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        for (String badSecret : List.of("", "short", "test-prefix-secret-0123456789abcdef012345", "shared-jwt-secret-0123456789abcdef0123456789")) {
            MailRedisKeyService prodSvc = new MailRedisKeyService(badSecret, true);
            ReflectionTestUtils.setField(prodSvc, "environment", prodEnv);
            ReflectionTestUtils.setField(prodSvc, "jwtSecret", "shared-jwt-secret-0123456789abcdef0123456789");
            assertThrows(IllegalStateException.class, prodSvc::validateOnStartup,
                    "prod 缺失或非法 MAIL_REDIS_KEY_HMAC_SECRET 必须在启动时失败");
        }

        // 3. 运行时缺失 HMAC 密钥且 failClosed=true -> 发码接口返回 503 且绝不调用 SES
        SesClient noSecretSes = mockOkSesClient();
        Harness noSecretHarness = buildControllerHarness(noSecretSes, true);
        ReflectionTestUtils.setField(noSecretHarness.verificationService, "mailRedisKeyService",
                new MailRedisKeyService("", true));
        noSecretHarness.mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr("198.51.100.88"); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + emailNorm + "\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("SERVICE_UNAVAILABLE"));
        verifyNoInteractions(noSecretSes);

        // 4. 全链路正常发码与异常 Redis 日志不得包含邮箱明文
        List<Logger> loggers = List.of(
                (Logger) LoggerFactory.getLogger(RateLimitService.class),
                (Logger) LoggerFactory.getLogger(EmailVerificationService.class),
                (Logger) LoggerFactory.getLogger(MailService.class),
                (Logger) LoggerFactory.getLogger(MailRedisKeyService.class),
                (Logger) LoggerFactory.getLogger(TencentCloudEmailProvider.class)
        );
        ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        logAppender.start();
        loggers.forEach(l -> l.addAppender(logAppender));
        try {
            String logCheckEmail = "pii_secret_check_" + id + "@163.com";
            tempEmails.add(logCheckEmail);
            if (isRedisReachable()) {
                String codeRes = springEmailVerificationService.createCode(
                        VerificationPurpose.REGISTER, logCheckEmail, "198.51.100.89", null).code();
                assertNotNull(codeRes);
                Set<String> allMailKeys = redisTemplate.keys("*" + springMailRedisKeyService.deriveEmailToken(logCheckEmail) + "*");
                assertNotNull(allMailKeys);
                assertFalse(allMailKeys.isEmpty(), "真实 Redis 应以 HMAC 键形式存在");
                tempRedisKeys.addAll(allMailKeys);
                Set<String> leakedPlainKeys = redisTemplate.keys("*" + logCheckEmail + "*");
                assertTrue(leakedPlainKeys == null || leakedPlainKeys.isEmpty(),
                        "真实 Redis 中绝不得存在包含原始邮箱的 Key");
            }
            for (ILoggingEvent event : logAppender.list) {
                assertFalse(event.getFormattedMessage().contains(logCheckEmail),
                        "应用日志不得出现原始邮箱明文: " + event.getFormattedMessage());
                assertFalse(event.getFormattedMessage().contains(emailNorm),
                        "应用日志不得出现原始邮箱明文: " + event.getFormattedMessage());
            }
        } finally {
            loggers.forEach(l -> l.detachAppender(logAppender));
        }
    }

    // ── Helpers ──

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void set(Instant next) {
            this.current = next;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private boolean isRedisReachable() {
        if (redisTemplate == null || redisTemplate.getConnectionFactory() == null) {
            return false;
        }
        try (RedisConnection conn = redisTemplate.getConnectionFactory().getConnection()) {
            return "PONG".equalsIgnoreCase(conn.ping());
        } catch (Exception e) {
            return false;
        }
    }

    private static SesClient mockOkSesClient() throws Exception {
        SesClient sesClient = mock(SesClient.class);
        when(sesClient.SendEmail(any(SendEmailRequest.class))).thenAnswer(inv -> {
            SendEmailResponse resp = new SendEmailResponse();
            resp.setMessageId("msg-ok-" + System.nanoTime());
            resp.setRequestId("req-ok-" + System.nanoTime());
            return resp;
        });
        return sesClient;
    }

    private Harness buildControllerHarness(SesClient sesClient, boolean failClosed) throws Exception {
        return buildControllerHarnessWithRedis(sesClient, null, failClosed);
    }

    private Harness buildControllerHarnessWithRedis(
            SesClient sesClient, StringRedisTemplate customRedis, boolean failClosed) throws Exception {
        RateLimitService limiter = new RateLimitService();
        if (customRedis != null) {
            ReflectionTestUtils.setField(limiter, "redisTemplate", customRedis);
        }

        MailRedisKeyService keyService = new MailRedisKeyService(
                "hardening-unit-test-hmac-secret-0123456789abcdef0123456789abcdef", failClosed);

        EmailVerificationService verificationService = new EmailVerificationService();
        ReflectionTestUtils.setField(verificationService, "rateLimitService", limiter);
        ReflectionTestUtils.setField(verificationService, "mailRedisKeyService", keyService);
        ReflectionTestUtils.setField(verificationService, "redisTemplate", customRedis);
        ReflectionTestUtils.setField(verificationService, "codeExpireSeconds", 600L);
        ReflectionTestUtils.setField(verificationService, "resendIntervalSeconds", 60L);
        ReflectionTestUtils.setField(verificationService, "maxSendsPerHour", 5);
        ReflectionTestUtils.setField(verificationService, "maxSendsPerDay", 10);
        ReflectionTestUtils.setField(verificationService, "maxSendsPerIpPerMinute", 2);
        ReflectionTestUtils.setField(verificationService, "maxSendsPerIpPer10Minutes", 5);
        ReflectionTestUtils.setField(verificationService, "maxSendsPerIpPerHour", 10);
        ReflectionTestUtils.setField(verificationService, "globalMaxSendsPerMinute", 30);
        ReflectionTestUtils.setField(verificationService, "globalMaxSendsPerHour", 100);
        ReflectionTestUtils.setField(verificationService, "globalMaxSendsPerDay", 200);
        ReflectionTestUtils.setField(verificationService, "sendLockTtlSeconds", 25L);
        ReflectionTestUtils.setField(verificationService, "failClosedOnRedisError", failClosed);

        TencentCloudEmailProvider tencentProvider = createTencentProviderWithMockSdk(sesClient);
        ReflectionTestUtils.setField(tencentProvider, "secretId", "dummy-hardening-id");
        ReflectionTestUtils.setField(tencentProvider, "secretKey", "dummy-hardening-key");
        ReflectionTestUtils.setField(tencentProvider, "region", "ap-guangzhou");
        ReflectionTestUtils.setField(tencentProvider, "endpoint", "ses.tencentcloudapi.com");
        ReflectionTestUtils.setField(tencentProvider, "from", "verify@notify.evezero.cn");
        ReflectionTestUtils.setField(tencentProvider, "fromName", "疫苗预约");
        ReflectionTestUtils.setField(tencentProvider, "templateId", 74833L);

        MailService mailService = new MailService(List.of(tencentProvider));
        ReflectionTestUtils.setField(mailService, "rateLimitService", limiter);
        ReflectionTestUtils.setField(mailService, "enabled", true);
        ReflectionTestUtils.setField(mailService, "providerType", "tencent");
        ReflectionTestUtils.setField(mailService, "defaultExpireSeconds", 600);
        ReflectionTestUtils.setField(mailService, "globalMaxSendsPerMinute", 30);
        ReflectionTestUtils.setField(mailService, "globalMaxSendsPerHour", 100);
        ReflectionTestUtils.setField(mailService, "globalMaxSendsPerDay", 200);
        ReflectionTestUtils.setField(mailService, "failClosedOnRedisError", failClosed);

        SysUserRepository userRepo = mock(SysUserRepository.class);

        AuthController authController = new AuthController();
        ReflectionTestUtils.setField(authController, "authenticationManager", mock(AuthenticationManager.class));
        ReflectionTestUtils.setField(authController, "jwtTokenProvider", mock(JwtTokenProvider.class));
        ReflectionTestUtils.setField(authController, "sysUserRepository", userRepo);
        ReflectionTestUtils.setField(authController, "loginAttemptService", mock(LoginAttemptService.class));
        ReflectionTestUtils.setField(authController, "emailVerificationService", verificationService);
        ReflectionTestUtils.setField(authController, "mailService", mailService);

        UserController userController = new UserController();
        ReflectionTestUtils.setField(userController, "sysUserRepository", userRepo);
        ReflectionTestUtils.setField(userController, "passwordEncoder", new BCryptPasswordEncoder());
        ReflectionTestUtils.setField(userController, "fileStorageService", mock(FileStorageService.class));
        ReflectionTestUtils.setField(userController, "emailVerificationService", verificationService);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(authController, userController)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        return new Harness(mvc, limiter, verificationService, mailService, userRepo);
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

    private record Harness(
            MockMvc mockMvc,
            RateLimitService rateLimitService,
            EmailVerificationService verificationService,
            MailService mailService,
            SysUserRepository userRepo
    ) {
    }
}
