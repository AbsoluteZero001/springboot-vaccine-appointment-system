package com.springboot.vaccineappointmentsystem.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.config.JwtTokenProvider;
import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SecurityAuditLogRepository;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService.VerificationPurpose;
import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.security.LocalCaptchaService;
import com.springboot.vaccineappointmentsystem.service.security.MailRedisKeyService;
import com.springboot.vaccineappointmentsystem.service.security.MailSecurityUnavailableException;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.RiskControlService;
import com.springboot.vaccineappointmentsystem.service.security.RiskControlService.RiskAssessment;
import com.springboot.vaccineappointmentsystem.service.security.RiskControlService.RiskLevel;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import com.springboot.vaccineappointmentsystem.service.security.TurnstileVerificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Phase 2 安全改造全链路自动化测试：
 * 认证接口滑动窗口限流、BCrypt 前置拦截、注册防枚举、Turnstile/图形验证码双通道、
 * 注册机风控评分与 NAT 恢复、临时邮箱拦截以及 Redis 邮件安全 Fail-Closed。
 */
@SpringBootTest(properties = {
        "security.risk-control.enabled=true"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase2AuthBotDefenseTest {

    private static final String REALISTIC_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/126.0.0.0 Safari/537.36";
    private static final AtomicInteger IP_SEQ = new AtomicInteger(10);
    private static final AtomicInteger SUFFIX_SEQ = new AtomicInteger(100);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SysUserRepository sysUserRepository;

    @Autowired
    private SecurityAuditLogRepository auditLogRepository;

    @SpyBean
    private PasswordEncoder passwordEncoder;

    @Autowired
    private EmailVerificationService emailVerificationService;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private MailRedisKeyService mailRedisKeyService;

    @Autowired
    private LocalCaptchaService localCaptchaService;

    @Autowired
    private RiskControlService riskControlService;

    @Autowired
    private SecurityAuditService securityAuditService;

    @MockBean
    private MailService mailService;

    private final List<String> createdUsernames = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<String> usedIps = new ArrayList<>();
    private final List<String> usedEmails = new ArrayList<>();
    private final List<String> extraRedisKeys = new ArrayList<>();
    private final AtomicReference<String> lastCapturedCode = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        Assumptions.assumeTrue(redisTemplate != null, "Phase 2 tests require active Redis");
        reset(mailService);
        clearInvocations(passwordEncoder);
        lastCapturedCode.set(null);
        doAnswer(inv -> {
            lastCapturedCode.set(inv.getArgument(1));
            return null;
        }).when(mailService).sendVerificationCode(anyString(), anyString(), anyInt());
        doAnswer(inv -> {
            lastCapturedCode.set(inv.getArgument(2));
            return null;
        }).when(mailService).sendVerificationCode(any(), anyString(), anyString(), anyInt(), any());
        when(mailService.getConfigurationStatus()).thenReturn(Map.of(
                "enabled", false,
                "activeProvider", "tencent",
                "providerRegistered", true,
                "configured", false,
                "circuitBreakerOpen", false
        ));
    }

    @AfterEach
    void tearDown() {
        for (String username : createdUsernames) {
            sysUserRepository.findByUsernameIgnoreCase(username).ifPresent(sysUserRepository::delete);
        }
        createdUsernames.clear();

        if (redisTemplate != null) {
            try {
                for (String ip : usedIps) {
                    Set<String> keys = redisTemplate.keys("*" + ip + "*");
                    if (keys != null && !keys.isEmpty()) {
                        redisTemplate.delete(keys);
                    }
                }
                for (String email : usedEmails) {
                    String token = mailRedisKeyService.deriveEmailToken(email);
                    Set<String> keys = redisTemplate.keys("*" + token + "*");
                    if (keys != null && !keys.isEmpty()) {
                        redisTemplate.delete(keys);
                    }
                }
                if (!extraRedisKeys.isEmpty()) {
                    redisTemplate.delete(extraRedisKeys);
                }
                for (Long uid : createdUserIds) {
                    redisTemplate.delete(List.of(
                            "rl:emailbind:sw:user:10m:" + uid,
                            "rl:phoneupd:sw:user:10m:" + uid,
                            "rl:pwdchg:sw:user:h:" + uid
                    ));
                }
                redisTemplate.delete(List.of(
                        "rl:mail:sw:global:m",
                        "rl:mail:sw:global:h",
                        "rl:mail:sw:global:d"
                ));
            } catch (Exception ignored) {
            }
        }
        createdUserIds.clear();
        try {
            if (!usedIps.isEmpty()) {
                var logs = auditLogRepository.findAll().stream()
                        .filter(l -> l.getClientIp() != null && usedIps.contains(l.getClientIp()))
                        .toList();
                if (!logs.isEmpty()) {
                    auditLogRepository.deleteAll(logs);
                }
            }
        } catch (Exception ignored) {
        }
        usedIps.clear();
        usedEmails.clear();
        extraRedisKeys.clear();
    }

    private String nextTestIp() {
        String ip = "203.0.113." + IP_SEQ.incrementAndGet();
        usedIps.add(ip);
        if (redisTemplate != null) {
            try {
                Set<String> stale = redisTemplate.keys("*" + ip + "*");
                if (stale != null && !stale.isEmpty()) {
                    redisTemplate.delete(stale);
                }
            } catch (Exception ignored) {
            }
        }
        return ip;
    }

    private String nextSuffix() {
        long mixed = (System.currentTimeMillis() % 10_000L) * 100L + (SUFFIX_SEQ.incrementAndGet() % 100);
        int sixDigits = (int) (100_000 + (mixed % 900_000));
        return String.format(Locale.ROOT, "%06d", sixDigits);
    }

    private SysUser createVerifiedUser(String username, String email, String phone, String rawPassword) {
        createdUsernames.add(username);
        usedEmails.add(email);
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setEmail(email);
        user.setPhone(phone);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setRole("ROLE_USER");
        user.setStatus(1);
        user.setEmailVerified(1);
        user.setPhoneVerified(0);
        user.setAccountStatus("ACTIVE");
        user.setTokenVersion(0);
        SysUser saved = sysUserRepository.save(user);
        createdUserIds.add(saved.getId());
        if (redisTemplate != null) {
            redisTemplate.delete(List.of(
                    "rl:emailbind:sw:user:10m:" + saved.getId(),
                    "rl:phoneupd:sw:user:10m:" + saved.getId(),
                    "rl:pwdchg:sw:user:h:" + saved.getId()
            ));
        }
        return saved;
    }

    private String seedKnownCaptchaDigest(String captchaId, String plainAnswer, long expireMillisFromNow) throws Exception {
        String saltHex = "0123456789abcdef0123456789abcdef";
        String normalizedAnswer = plainAnswer.trim().toUpperCase(Locale.ROOT);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        String payload = saltHex + ":" + captchaId + ":" + normalizedAnswer;
        String digestHex = HexFormat.of().formatHex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
        long expireAt = System.currentTimeMillis() + expireMillisFromNow;
        String key = "auth:captcha:" + captchaId;
        extraRedisKeys.add(key);
        redisTemplate.opsForValue().set(key, saltHex + "|" + digestHex + "|" + expireAt, Duration.ofSeconds(120));
        return key;
    }

    // ── 1. 注册 IP 第 5 次允许，第 6 次返回 429 ─────────────────────────
    @Test
    void registerIpLimitAllowsFifthAndRejectsSixthWith429() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();

        for (int i = 1; i <= 5; i++) {
            String email = "alice" + i + "_" + suffix + "@qq.com";
            usedEmails.add(email);
            mockMvc.perform(post("/api/users/register")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "p2u_" + suffix + "_" + i,
                                    "password", "Pass123456",
                                    "confirmPassword", "Pass123456",
                                    "email", email,
                                    "emailCode", "999999"
                            ))))
                    .andExpect(status().isBadRequest())
                    .andExpect(status().is(not(429)));
        }

        String blockedEmail = "p2reg_" + suffix + "_6@qq.com";
        usedEmails.add(blockedEmail);
        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "p2u_" + suffix + "_6",
                                "password", "Pass123456",
                                "confirmPassword", "Pass123456",
                                "email", blockedEmail,
                                "emailCode", "999999"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.retryAfter", greaterThan(0)));
    }

    // ── 2. 注册 10 分钟及 1 小时窗口 ─────────────────────────────────────
    @Test
    void register10MinAnd1HourWindowsEnforced() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();

        // 先触发 5 次（触达 5/10m 上限）
        for (int i = 1; i <= 5; i++) {
            String email = "winuser" + i + "_" + suffix + "@qq.com";
            usedEmails.add(email);
            mockMvc.perform(post("/api/users/register")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "p2w_" + suffix + "_" + i,
                                    "password", "Pass123456",
                                    "email", email,
                                    "emailCode", "999999"
                            ))))
                    .andExpect(status().isBadRequest());
        }

        // 模拟 10 分钟窗口滑出，清理 10m 限流键与连续失败风险计数，保留 1h ZSET 记录
        redisTemplate.delete(List.of("rl:reg:sw:ip:10m:" + ip, "risk:ip:regfail:" + ip));

        // 在同一 1 小时内继续第 6~10 次允许，第 11 次触发 1 小时窗口上限 (10/1h)
        for (int i = 6; i <= 10; i++) {
            String email = "winuser" + i + "_" + suffix + "@qq.com";
            usedEmails.add(email);
            mockMvc.perform(post("/api/users/register")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "p2w_" + suffix + "_" + i,
                                    "password", "Pass123456",
                                    "email", email,
                                    "emailCode", "999999"
                            ))))
                    .andExpect(status().isBadRequest());
        }

        String eleventhEmail = "p2win_" + suffix + "_11@qq.com";
        usedEmails.add(eleventhEmail);
        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "p2w_" + suffix + "_11",
                                "password", "Pass123456",
                                "email", eleventhEmail,
                                "emailCode", "999999"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));
    }

    // ── 3. 登录第 10 次允许，第 11 次返回 429 ────────────────────────────
    @Test
    void loginIpTotalLimitAllowsTenthAndRejectsEleventh() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String username = "p2login_" + suffix;
        createVerifiedUser(username, username + "@qq.com", null, "Pass123456");

        for (int i = 1; i <= 10; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "account", username,
                                    "password", "Pass123456"
                            ))))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(post("/api/auth/login")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", username,
                                "password", "Pass123456"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));
    }

    // ── 4. 并发登录请求在 BCrypt 之前拦截 ─────────────────────────────────
    @Test
    void concurrentLoginRequestsBlockedBeforeBcrypt() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String username = "p2conclogin_" + suffix;
        createVerifiedUser(username, username + "@qq.com", null, "Pass123456");
        clearInvocations(passwordEncoder);

        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger okCount = new AtomicInteger(0);
        AtomicInteger rateLimitedCount = new AtomicInteger(0);
        String body = objectMapper.writeValueAsString(Map.of("account", username, "password", "Pass123456"));

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    int status = mockMvc.perform(post("/api/auth/login")
                                    .with(req -> {
                                        req.setRemoteAddr(ip);
                                        return req;
                                    })
                                    .header("User-Agent", REALISTIC_UA)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn().getResponse().getStatus();
                    if (status == 200) {
                        okCount.incrementAndGet();
                    } else if (status == 429) {
                        rateLimitedCount.incrementAndGet();
                    }
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        assertTrue(done.await(20, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertEquals(10, okCount.get(), "入口 IP 限流最多放行 10 个登录请求");
        assertEquals(10, rateLimitedCount.get(), "其余 10 个并发登录必须在入口即被 429 拦截");
        verify(passwordEncoder, atMost(10)).matches(any(), anyString());
    }

    // ── 5. 密码重置单 IP 3 次/10 分钟 ────────────────────────────────────
    @Test
    void passwordResetSingleIpLimitThreePerTenMinutes() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();

        for (int i = 1; i <= 3; i++) {
            String nonexistent = "noexist_" + suffix + "_" + i + "@qq.com";
            usedEmails.add(nonexistent);
            var expectMatcher = (i <= 2) ? status().isBadRequest() : status().isForbidden();
            mockMvc.perform(post("/api/auth/password/reset")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "email", nonexistent,
                                    "emailCode", "123456",
                                    "newPassword", "NewPass123",
                                    "confirmPassword", "NewPass123"
                            ))))
                    .andExpect(expectMatcher);
        }

        String fourthEmail = "noexist_" + suffix + "_4@qq.com";
        usedEmails.add(fourthEmail);
        mockMvc.perform(post("/api/auth/password/reset")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", fourthEmail,
                                "emailCode", "123456",
                                "newPassword", "NewPass123",
                                "confirmPassword", "NewPass123"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));
    }

    // ── 6. 密码重置单邮箱限流 (5 次/10 分钟) ─────────────────────────────
    @Test
    void passwordResetSingleEmailLimitFivePerTenMinutes() throws Exception {
        String suffix = nextSuffix();
        String targetEmail = "p2rstemail_" + suffix + "@qq.com";
        usedEmails.add(targetEmail);

        for (int i = 1; i <= 5; i++) {
            String ip = nextTestIp();
            mockMvc.perform(post("/api/auth/password/reset")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "email", targetEmail,
                                    "emailCode", "654321",
                                    "newPassword", "NewPass123",
                                    "confirmPassword", "NewPass123"
                            ))))
                    .andExpect(status().isBadRequest());
        }

        String sixthIp = nextTestIp();
        mockMvc.perform(post("/api/auth/password/reset")
                        .with(req -> {
                            req.setRemoteAddr(sixthIp);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", targetEmail,
                                "emailCode", "654321",
                                "newPassword", "NewPass123",
                                "confirmPassword", "NewPass123"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));

        // 验证 Redis Key 使用 HMAC 而不包含明文邮箱
        Set<String> plainKeys = redisTemplate.keys("*" + targetEmail + "*");
        assertTrue(plainKeys == null || plainKeys.isEmpty(), "Redis Key 不应包含明文邮箱");
    }

    // ── 7. 邮箱绑定单用户限流 (5 次/10 分钟) ─────────────────────────────
    @Test
    void emailBindUserLimitFivePerTenMinutes() throws Exception {
        String suffix = nextSuffix();
        String username = "p2bind_" + suffix;
        SysUser user = createVerifiedUser(username, username + "@qq.com", null, "Pass123456");
        String jwt = jwtTokenProvider.generateAccessToken(user);

        for (int i = 1; i <= 5; i++) {
            String ip = nextTestIp();
            String candidateEmail = "newbind_" + suffix + "_" + i + "@qq.com";
            usedEmails.add(candidateEmail);
            mockMvc.perform(post("/api/auth/email/bind")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("Authorization", "Bearer " + jwt)
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "currentPassword", "WrongPass",
                                    "email", candidateEmail,
                                    "emailCode", "123456"
                            ))))
                    .andExpect(status().isBadRequest());
        }

        String sixthIp = nextTestIp();
        String sixthEmail = "newbind_" + suffix + "_6@qq.com";
        usedEmails.add(sixthEmail);
        mockMvc.perform(post("/api/auth/email/bind")
                        .with(req -> {
                            req.setRemoteAddr(sixthIp);
                            return req;
                        })
                        .header("Authorization", "Bearer " + jwt)
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", "WrongPass",
                                "email", sixthEmail,
                                "emailCode", "123456"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));
    }

    // ── 8. 手机号修改单用户限流与身份归属校验 ────────────────────────────
    @Test
    void phoneChangeUserLimitFivePerTenMinutesAndSelfCheck() throws Exception {
        String suffix = nextSuffix();
        SysUser owner = createVerifiedUser("p2ph1_" + suffix, "p2ph1_" + suffix + "@qq.com", null, "Pass123456");
        SysUser other = createVerifiedUser("p2ph2_" + suffix, "p2ph2_" + suffix + "@qq.com", null, "Pass123456");
        String ownerJwt = jwtTokenProvider.generateAccessToken(owner);
        String otherJwt = jwtTokenProvider.generateAccessToken(other);
        String ip0 = nextTestIp();

        // 越权校验：他人 JWT 尝试修改 owner 手机号必须被 403 拒绝
        mockMvc.perform(put("/api/users/" + owner.getId() + "/phone")
                        .with(req -> {
                            req.setRemoteAddr(ip0);
                            return req;
                        })
                        .header("Authorization", "Bearer " + otherJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", "Pass123456",
                                "phone", "13800138000"
                        ))))
                .andExpect(status().isForbidden());

        // 本人 JWT 跨 IP 调用：前 5 次通过限流（因密码错误返回 400），第 6 次返回 429
        for (int i = 1; i <= 5; i++) {
            String ip = nextTestIp();
            mockMvc.perform(put("/api/users/" + owner.getId() + "/phone")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("Authorization", "Bearer " + ownerJwt)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "currentPassword", "WrongPass",
                                    "phone", "1380013800" + i
                            ))))
                    .andExpect(status().isBadRequest());
        }

        String sixthIp = nextTestIp();
        mockMvc.perform(put("/api/users/" + owner.getId() + "/phone")
                        .with(req -> {
                            req.setRemoteAddr(sixthIp);
                            return req;
                        })
                        .header("Authorization", "Bearer " + ownerJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", "WrongPass",
                                "phone", "13800138006"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));
    }

    // ── 9. deviceId 伪造/省略不能绕过 IP 限流 ─────────────────────────────
    @Test
    void spoofedOrOmittedDeviceIdCannotBypassIpLimit() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();

        for (int i = 1; i <= 5; i++) {
            String email = "devuser" + i + "_" + suffix + "@qq.com";
            String bodyDevice = "body-spoof-" + suffix + "-" + i;
            usedEmails.add(email);
            extraRedisKeys.add("rl:reg:sw:dev:h:" + bodyDevice);
            mockMvc.perform(post("/api/users/register")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .header("X-Device-Id", "spoofed-device-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "p2d_" + suffix + "_" + i,
                                    "password", "Pass123456",
                                    "email", email,
                                    "emailCode", "999999",
                                    "deviceId", bodyDevice
                            ))))
                    .andExpect(status().isBadRequest());
        }

        // 第 6 次完全省略 deviceId 依然应被同一 IP 限流拦截
        String blockedEmail = "p2dev_" + suffix + "_6@qq.com";
        usedEmails.add(blockedEmail);
        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "p2d_" + suffix + "_6",
                                "password", "Pass123456",
                                "email", blockedEmail,
                                "emailCode", "999999"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"));
    }

    // ── 10. 注册账号枚举防护 & 用户名冲突不误消耗有效验证码 ──────────────
    @Test
    void registerAccountEnumerationProtectionAndValidCodePreservation() throws Exception {
        String suffix = nextSuffix();
        String existingUsername = "p2exist_" + suffix;
        String existingEmail = existingUsername + "@qq.com";
        createVerifiedUser(existingUsername, existingEmail, null, "Pass123456");

        String attackerIp = nextTestIp();
        // A. 未持有正确验证码时，提交已存在的用户名与邮箱，绝不可返回“用户名已存在/邮箱已被注册”枚举结果
        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(attackerIp);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", existingUsername,
                                "password", "Pass123456",
                                "email", existingEmail,
                                "emailCode", "000000"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("邮箱验证码")))
                .andExpect(jsonPath("$.error", not(containsString("已被注册"))))
                .andExpect(jsonPath("$.error", not(containsString("已存在"))));

        // B. 合法用户获取真实验证码后误填已占用用户名，失败后验证码仍保留有效，更换用户名可成功完成注册
        String legitIp = nextTestIp();
        String newEmail = "p2legit_" + suffix + "@qq.com";
        usedEmails.add(newEmail);
        var codeRes = emailVerificationService.createCode(VerificationPurpose.REGISTER, newEmail, legitIp, null);
        assertTrue(codeRes.success());

        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(legitIp);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", existingUsername,
                                "password", "Pass123456",
                                "email", newEmail,
                                "emailCode", codeRes.code()
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("用户名已存在")));

        String freshUsername = "p2legit_" + suffix;
        createdUsernames.add(freshUsername);
        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(legitIp);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", freshUsername,
                                "password", "Pass123456",
                                "email", newEmail,
                                "emailCode", codeRes.code()
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(freshUsername));
    }

    // ── 11. Turnstile 服务端校验 + 不暴露 SecretKey ──────────────────────
    @Test
    void turnstileServerSideVerificationEnforcedAndSecretNotExposed() throws Exception {
        mockMvc.perform(get("/api/auth/security-config"))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("secretKey"))))
                .andExpect(jsonPath("$.localCaptchaEnabled").value(true));

        AtomicReference<String> lastForm = new AtomicReference<>();
        AtomicReference<String> replyJson = new AtomicReference<>("{\"success\":false}");
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/siteverify", exchange -> {
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            lastForm.set(form);
            byte[] resp = replyJson.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        server.start();
        try {
            SecurityProperties props = new SecurityProperties();
            props.getTurnstile().setEnabled(true);
            props.getTurnstile().setMode("always");
            props.getTurnstile().setSiteKey("test-site-key");
            props.getTurnstile().setSecretKey("test-secret-key-never-exposed");
            props.getTurnstile().setVerifyUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/siteverify");
            props.getTurnstile().setTimeoutSeconds(2);

            TurnstileVerificationService tsService = new TurnstileVerificationService(
                    props, objectMapper, rateLimitService, securityAuditService);

            var rejected = tsService.verify("fake-token", "203.0.113.1");
            assertFalse(rejected.success());
            assertTrue(lastForm.get().contains("secret=test-secret-key-never-exposed"));
            assertTrue(lastForm.get().contains("response=fake-token"));

            replyJson.set("{\"success\":true}");
            var passed = tsService.verify("real-cf-token", "203.0.113.1");
            assertTrue(passed.success());
        } finally {
            server.stop(0);
        }
    }

    // ── 12. Turnstile 失效时不能默认放行 ─────────────────────────────────
    @Test
    void turnstileOutageDoesNotAutoPassAndSwitchesToLocalCaptcha() throws Exception {
        com.sun.net.httpserver.HttpServer downServer = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        downServer.createContext("/siteverify", exchange -> {
            byte[] resp = "bad gateway".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(502, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        downServer.start();
        try {
            String siteverifyUrl = "http://127.0.0.1:" + downServer.getAddress().getPort() + "/siteverify";

            SecurityProperties noFallbackProps = new SecurityProperties();
            noFallbackProps.getTurnstile().setEnabled(true);
            noFallbackProps.getTurnstile().setMode("always");
            noFallbackProps.getTurnstile().setSiteKey("test-site-key");
            noFallbackProps.getTurnstile().setSecretKey("test-secret-key");
            noFallbackProps.getTurnstile().setVerifyUrl(siteverifyUrl);
            noFallbackProps.getTurnstile().setTimeoutSeconds(2);
            noFallbackProps.getTurnstile().setFallbackToLocalCaptcha(false);

            TurnstileVerificationService timeoutServiceNoFallback = new TurnstileVerificationService(
                    noFallbackProps, objectMapper, rateLimitService, securityAuditService);
            var noFallbackOutcome = timeoutServiceNoFallback.verifyChallenge(
                    true, "any-token", null, null, "203.0.113.2", localCaptchaService);
            assertFalse(noFallbackOutcome.success(), "Turnstile 异常且禁止回退时绝不允许默认放行");

            SecurityProperties fallbackProps = new SecurityProperties();
            fallbackProps.getTurnstile().setEnabled(true);
            fallbackProps.getTurnstile().setMode("always");
            fallbackProps.getTurnstile().setSiteKey("test-site-key");
            fallbackProps.getTurnstile().setSecretKey("test-secret-key");
            fallbackProps.getTurnstile().setVerifyUrl(siteverifyUrl);
            fallbackProps.getTurnstile().setTimeoutSeconds(2);
            fallbackProps.getTurnstile().setFallbackToLocalCaptcha(true);

            TurnstileVerificationService timeoutServiceWithFallback = new TurnstileVerificationService(
                    fallbackProps, objectMapper, rateLimitService, securityAuditService);
            var challengePrompt = timeoutServiceWithFallback.verifyChallenge(
                    true, "any-token", null, null, "203.0.113.2", localCaptchaService);
            assertFalse(challengePrompt.success());
            assertEquals("local", challengePrompt.channel());
            assertTrue(challengePrompt.localCaptchaAvailable());

            var cap = localCaptchaService.generateCaptcha();
            seedKnownCaptchaDigest(cap.captchaId(), "W9Q2", 120_000);
            var fallbackPassed = timeoutServiceWithFallback.verifyChallenge(
                    true, "any-token", cap.captchaId(), "w9q2", "203.0.113.2", localCaptchaService);
            assertTrue(fallbackPassed.success());
            assertEquals("local", fallbackPassed.channel());
        } finally {
            downServer.stop(0);
        }
    }

    // ── 13. 本地图形验证码一次性消费 & 不存储/打印明文 ──────────────────
    @Test
    void localCaptchaSingleUseAtomicConsumption() throws Exception {
        String ip = nextTestIp();
        MvcResult res = mockMvc.perform(get("/api/auth/captcha")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.captchaId").isNotEmpty())
                .andExpect(jsonPath("$.data.imageBase64", containsString("data:image/png;base64,")))
                .andExpect(jsonPath("$.data.expireSeconds").value(120))
                .andReturn();

        JsonNode data = objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
        String captchaId = data.path("captchaId").asText();
        String redisKey = "auth:captcha:" + captchaId;
        extraRedisKeys.add(redisKey);

        String storedRaw = redisTemplate.opsForValue().get(redisKey);
        assertNotNull(storedRaw);
        assertEquals(3, storedRaw.split("\\|").length, "Redis 应保存加盐 SHA-256 摘要，而非明文答案");

        // 注入可知测试答案并验证并发仅一次可成功消费
        seedKnownCaptchaDigest(captchaId, "K7M4", 120_000);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(8);
        AtomicInteger wins = new AtomicInteger(0);
        for (int i = 0; i < 8; i++) {
            pool.submit(() -> {
                try {
                    start.await(3, TimeUnit.SECONDS);
                    if (localCaptchaService.verifyAndConsume(captchaId, "k7m4")) {
                        wins.incrementAndGet();
                    }
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(10, TimeUnit.SECONDS));
        pool.shutdownNow();

        assertEquals(1, wins.get(), "图形验证码在并发场景下只允许成功消费 1 次");
        assertNull(redisTemplate.opsForValue().get(redisKey), "消费后 Key 应立即删除");

        // 再次验证错误的验证码也会立即作废同一 captchaId，防止同一图被反复试错
        var cap2 = localCaptchaService.generateCaptcha();
        seedKnownCaptchaDigest(cap2.captchaId(), "X3P9", 120_000);
        assertFalse(localCaptchaService.verifyAndConsume(cap2.captchaId(), "WRONG"));
        assertFalse(localCaptchaService.verifyAndConsume(cap2.captchaId(), "X3P9"));
    }

    // ── 14. 图形验证码过期后拒绝校验 ────────────────────────────────────
    @Test
    void localCaptchaExpiresAndRejectsExpiredEntry() throws Exception {
        var cap = localCaptchaService.generateCaptcha();
        seedKnownCaptchaDigest(cap.captchaId(), "H8N3", -1_000L);
        assertFalse(localCaptchaService.verifyAndConsume(cap.captchaId(), "H8N3"),
                "已过期图形验证码必须被拒绝");
    }

    // ── 15. 临时邮箱域名限制（不误伤正常邮箱与已有账号登录） ────────────
    @Test
    void disposableEmailBlockedOnRegisterAndSendCodeButNotLogin() throws Exception {
        assertTrue(riskControlService.isDisposableEmail("bot123@mailinator.com"));
        assertTrue(riskControlService.isDisposableEmail("bot@sub.tempmail.com"));
        assertFalse(riskControlService.isDisposableEmail("normal_user@qq.com"));
        assertFalse(riskControlService.isDisposableEmail("normal_user@163.com"));
        assertFalse(riskControlService.isDisposableEmail("normal_user@gmail.com"));
        assertFalse(riskControlService.isDisposableEmail("normal_user@outlook.com"));

        String ip = nextTestIp();
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", "disposable_" + nextSuffix() + "@mailinator.com",
                                "purpose", "REGISTER"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TEMP_EMAIL_BLOCKED"));

        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "tempu_" + nextSuffix(),
                                "password", "Pass123456",
                                "email", "temp_" + nextSuffix() + "@10minutemail.com",
                                "emailCode", "123456"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("TEMP_EMAIL_BLOCKED"));

        // 历史用户登录即使包含非常规或曾经注册域名也不受临时邮箱规则误伤
        String suffix = nextSuffix();
        String legacyEmail = "legacy_" + suffix + "@mailinator.com";
        String legacyUser = "p2legacy_" + suffix;
        createVerifiedUser(legacyUser, legacyEmail, null, "Pass123456");

        mockMvc.perform(post("/api/auth/login")
                        .with(req -> {
                            req.setRemoteAddr(nextTestIp());
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", legacyEmail,
                                "password", "Pass123456"
                        ))))
                .andExpect(status().isOk());
    }

    // ── 16. 风险评分 0~39 / 40~79 / 80~100 分层与不单凭 UA 封禁 ──────────
    @Test
    void riskControlScoringTiersAndNonUaOnlyBlocking() {
        String ip = nextTestIp();
        // 正常用户请求（<40 分）直接放行
        RiskAssessment low = riskControlService.evaluate(ip, "alice_wang@qq.com", "dev-normal", REALISTIC_UA);
        assertTrue(low.score() < 40);
        assertEquals(RiskLevel.LOW, low.level());
        assertFalse(low.challengeRequired());
        assertFalse(low.temporarilyBlocked());

        // 仅缺失/异常 User-Agent 不触发阻断（+10 < 40）
        RiskAssessment uaOnly = riskControlService.evaluate(ip, "alice_wang@qq.com", "dev-normal", "curl/8.0");
        assertEquals(RiskLevel.LOW, uaOnly.level());
        assertFalse(uaOnly.temporarilyBlocked());

        // 随机前缀（+20）+ 异常 UA（+10）= 30（< 40，尚未触达人机阈值）
        RiskAssessment randomPrefixCheck = riskControlService.evaluate(
                ip, "k9x2m7p4q1z8@qq.com", "dev-normal", "curl/8.0");
        assertTrue(randomPrefixCheck.triggeredSignals().contains("RANDOM_EMAIL_PREFIX"));
        assertTrue(randomPrefixCheck.score() >= 30);

        // 同 IP 多不同邮箱 (+25) + 多次发码未注册 (+30) => 55 分（中风险，要求人机验证）
        for (int i = 1; i <= 3; i++) {
            String e = "bot_target_" + i + "@qq.com";
            usedEmails.add(e);
            riskControlService.recordEmailCodeSignal(ip, e, "dev-bot");
        }
        RiskAssessment medium = riskControlService.evaluate(ip, "alice_wang@qq.com", "dev-normal", REALISTIC_UA);
        assertTrue(medium.score() >= 40 && medium.score() < 80, "应处于 40~79 中风险区间，实际=" + medium.score());
        assertEquals(RiskLevel.MEDIUM, medium.level());
        assertTrue(medium.challengeRequired());
        assertFalse(medium.temporarilyBlocked());

        // 叠加高频注册失败 (+25) => 80 分（高风险，触发临时限制与风险阻断标记）
        for (int i = 0; i < 3; i++) {
            riskControlService.recordRegisterFailure(ip, "bot_fail_" + i + "@qq.com", "dev-bot");
        }
        RiskAssessment high = riskControlService.evaluate(ip, "alice_wang@qq.com", "dev-normal", REALISTIC_UA);
        assertTrue(high.score() >= 80, "应达到 80~100 高风险区间，实际=" + high.score());
        assertEquals(RiskLevel.HIGH, high.level());
        assertTrue(high.temporarilyBlocked());
    }

    // ── 17. 高风险临时限制自动过期恢复 ───────────────────────────────────
    @Test
    void highRiskTemporaryBlockAutoExpires() throws Exception {
        String ip = nextTestIp();
        for (int i = 1; i <= 3; i++) {
            String e = "exp_" + i + "@qq.com";
            usedEmails.add(e);
            riskControlService.recordEmailCodeSignal(ip, e, "dev-exp");
            riskControlService.recordRegisterFailure(ip, e, "dev-exp");
        }
        // 触发临时限制（未带人机验证时返回 429 + captchaRequired=true）
        String target = "exp_target_" + nextSuffix() + "@qq.com";
        usedEmails.add(target);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", target,
                                "purpose", "REGISTER"
                        ))))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.captchaRequired").value(true));

        // 模拟 TTL 过期：将临时限制与高分计数器清理/过期
        assertNotNull(redisTemplate.opsForValue().get("risk:blk:ip:" + ip));
        redisTemplate.expire("risk:blk:ip:" + ip, Duration.ofMillis(40));
        redisTemplate.delete(List.of("risk:ip:emails:" + ip, "risk:ip:unreg:" + ip, "risk:ip:regfail:" + ip));
        Thread.sleep(90);

        String recoverEmail = "exp_recover_" + nextSuffix() + "@qq.com";
        usedEmails.add(recoverEmail);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", recoverEmail,
                                "purpose", "REGISTER"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    // ── 18. 共享 NAT 用户通过人机验证后恢复且绝不误封 /24 网段 ───────────
    @Test
    void sharedNatUserRecoversAfterHumanChallengeWithoutSubnetBan() throws Exception {
        String natIp = "203.0.113." + IP_SEQ.incrementAndGet();
        usedIps.add(natIp);
        String neighborSameSubnetIp = "203.0.113." + IP_SEQ.incrementAndGet();
        usedIps.add(neighborSameSubnetIp);

        for (int i = 1; i <= 3; i++) {
            String e = "nat_" + i + "@qq.com";
            usedEmails.add(e);
            riskControlService.recordEmailCodeSignal(natIp, e, "dev-nat");
            riskControlService.recordRegisterFailure(natIp, e, "dev-nat");
        }

        // 同 /24 网段邻居 IP 完全不受影响
        RiskAssessment neighborRisk = riskControlService.evaluate(
                neighborSameSubnetIp, "neighbor@qq.com", "dev-neighbor", REALISTIC_UA);
        assertEquals(RiskLevel.LOW, neighborRisk.level(), "绝不可因单个 NAT IP 异常而牵连同 /24 网段");

        // NAT 同出口正常用户获取并提交本地图形验证码，验证通过后解除临时限制并允许正常发码
        var cap = localCaptchaService.generateCaptcha();
        seedKnownCaptchaDigest(cap.captchaId(), "N4T8", 120_000);
        String natEmail = "nat_legit_" + nextSuffix() + "@qq.com";
        usedEmails.add(natEmail);

        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> {
                            req.setRemoteAddr(natIp);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", natEmail,
                                "purpose", "REGISTER",
                                "captchaId", cap.captchaId(),
                                "captchaCode", "N4T8"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 通行令牌生效后，同 NAT 用户的后续注册也不再被临时阻断
        assertTrue(riskControlService.hasActiveNatPass(natIp));
        String code = lastCapturedCode.get();
        assertNotNull(code);
        String natUser = "p2nat_" + nextSuffix();
        createdUsernames.add(natUser);
        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(natIp);
                            return req;
                        })
                        .header("User-Agent", REALISTIC_UA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", natUser,
                                "password", "Pass123456",
                                "email", natEmail,
                                "emailCode", code
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(natUser));
    }

    // ── 19. Redis 故障时邮件与本地验证码安全路径仍 Fail-Closed (503) ──────
    @Test
    void redisFailureStillFailClosesMailAndCaptchaPaths() throws Exception {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        doThrow(new RedisConnectionFailureException("Redis down")).when(brokenRedis).opsForValue();
        doThrow(new RedisConnectionFailureException("Redis down"))
                .when(brokenRedis).execute(any(), anyList(), any(Object[].class));
        doThrow(new RedisConnectionFailureException("Redis down"))
                .when(brokenRedis).execute(any(), anyList());

        Object originalEmailRedis = ReflectionTestUtils.getField(emailVerificationService, "redisTemplate");
        Object originalRateRedis = ReflectionTestUtils.getField(rateLimitService, "redisTemplate");
        Object originalCaptchaRedis = ReflectionTestUtils.getField(localCaptchaService, "redisTemplate");

        try {
            ReflectionTestUtils.setField(emailVerificationService, "redisTemplate", brokenRedis);
            ReflectionTestUtils.setField(rateLimitService, "redisTemplate", brokenRedis);
            ReflectionTestUtils.setField(localCaptchaService, "redisTemplate", brokenRedis);

            String ip = nextTestIp();
            String email = "failclosed_" + nextSuffix() + "@qq.com";
            usedEmails.add(email);

            mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> {
                                req.setRemoteAddr(ip);
                                return req;
                            })
                            .header("User-Agent", REALISTIC_UA)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "email", email,
                                    "purpose", "REGISTER"
                            ))))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.errorCode").value("SERVICE_UNAVAILABLE"));

            verifyNoInteractions(mailService);

            mockMvc.perform(get("/api/auth/captcha")
                            .with(req -> {
                                req.setRemoteAddr(nextTestIp());
                                return req;
                            }))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.errorCode").value("SERVICE_UNAVAILABLE"));

            assertThrows(MailSecurityUnavailableException.class,
                    () -> localCaptchaService.verifyAndConsume("any-id", "ABCD"));
        } finally {
            ReflectionTestUtils.setField(emailVerificationService, "redisTemplate", originalEmailRedis);
            ReflectionTestUtils.setField(rateLimitService, "redisTemplate", originalRateRedis);
            ReflectionTestUtils.setField(localCaptchaService, "redisTemplate", originalCaptchaRedis);
        }
    }
}
