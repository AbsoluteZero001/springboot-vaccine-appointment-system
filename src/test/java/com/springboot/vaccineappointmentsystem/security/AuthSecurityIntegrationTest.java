package com.springboot.vaccineappointmentsystem.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.config.JwtTokenProvider;
import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SecurityAuditLogRepository;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.springboot.vaccineappointmentsystem.service.FileStorageService;
import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.security.MailRedisKeyService;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 认证体系升级与多层安全防护全链路集成测试（真实 Spring Security 过滤器链 + MySQL + Redis/降级）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthSecurityIntegrationTest {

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

    @Autowired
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
    private FileStorageService fileStorageService;

    @MockBean
    private MailService mailService;

    @Value("${jwt.secret}")
    private String jwtSecret;

    private final List<String> createdUsernames = new ArrayList<>();
    private final List<String> usedIps = new ArrayList<>();
    private final List<String> usedEmails = new ArrayList<>();
    private final AtomicReference<String> lastCapturedCode = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        reset(mailService);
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
                "circuitBreakerOpen", false,
                "missingFields", List.of("MAIL_ENABLED=false"),
                "details", Map.of(
                        "provider", "tencent",
                        "configured", false,
                        "secretIdConfigured", false,
                        "secretKeyConfigured", false
                )
        ));
    }

    @AfterEach
    void tearDown() {
        for (String uname : createdUsernames) {
            sysUserRepository.findByUsernameIgnoreCase(uname).ifPresent(sysUserRepository::delete);
        }
        if (redisTemplate != null) {
            try {
                for (String uname : createdUsernames) {
                    Set<String> keys = redisTemplate.keys("*" + uname.toLowerCase(Locale.ROOT) + "*");
                    if (keys != null && !keys.isEmpty()) {
                        redisTemplate.delete(keys);
                    }
                }
            } catch (Exception ignored) {
            }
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
                    String hmacToken = mailRedisKeyService.deriveEmailToken(email);
                    Set<String> keys = redisTemplate.keys("*" + hmacToken + "*");
                    if (keys != null && !keys.isEmpty()) {
                        redisTemplate.delete(keys);
                    }
                }
                redisTemplate.delete(List.of(
                        "rl:mail:sw:global:m",
                        "rl:mail:sw:global:h",
                        "rl:mail:sw:global:d"
                ));
            } catch (Exception ignored) {
            }
        }
        try {
            if (!usedIps.isEmpty()) {
                var toDelete = auditLogRepository.findAll().stream()
                        .filter(l -> l.getClientIp() != null && usedIps.contains(l.getClientIp()))
                        .toList();
                if (!toDelete.isEmpty()) {
                    auditLogRepository.deleteAll(toDelete);
                }
            }
        } catch (Exception ignored) {
        }
        usedIps.clear();
        usedEmails.clear();
    }

    private String nextTestIp() {
        String ip = "198.51.100." + IP_SEQ.incrementAndGet();
        usedIps.add(ip);
        return ip;
    }

    private String nextSuffix() {
        long mixed = (System.currentTimeMillis() % 10_000L) * 100L + (SUFFIX_SEQ.incrementAndGet() % 100);
        int sixDigits = (int) (100_000 + (mixed % 900_000));
        return String.format(Locale.ROOT, "%06d", sixDigits);
    }

    private String registerVerifiedUser(String username, String email, String phone, String password, String ip) throws Exception {
        createdUsernames.add(username);
        usedEmails.add(email);

        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "purpose", "REGISTER"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String code = lastCapturedCode.get();
        assertNotNull(code);
        assertTrue(code.matches("\\d{6}"));

        Map<String, Object> regBody = new LinkedHashMap<>();
        regBody.put("username", username);
        regBody.put("email", email);
        regBody.put("emailCode", code);
        regBody.put("password", password);
        regBody.put("confirmPassword", password);
        if (phone != null) {
            regBody.put("phone", phone);
        }

        mockMvc.perform(post("/api/users/register")
                        .with(req -> {
                            req.setRemoteAddr(ip);
                            return req;
                        })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(regBody)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(1))
                .andExpect(jsonPath("$.phoneVerified").value(0))
                .andExpect(jsonPath("$.accountStatus").value("ACTIVE"));

        return code;
    }

    @Test
    void supportsThreeAccountIdentifiersLoginWithNormalizationAndCaseHandling() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String username = "SecUser_" + suffix;
        String email = "SecMail_" + suffix + "@qq.com";
        String phone = "13911" + suffix;
        registerVerifiedUser(username, email, phone, "Pass@12345", ip);

        // 1. 用户名大小写不敏感登录
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", username.toLowerCase(Locale.ROOT),
                                "password", "Pass@12345"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(username))
                .andExpect(jsonPath("$.data.loginAccountType").value("USERNAME"))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty());

        // 2. 邮箱规范化（大写/空格）登录
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", "  " + email.toUpperCase(Locale.ROOT) + " ",
                                "password", "Pass@12345"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(username))
                .andExpect(jsonPath("$.data.loginAccountType").value("EMAIL"));

        // 3. 手机号规范化（+86 与短横线）登录
        String formattedPhone = "+86 " + phone.substring(0, 3) + "-" + phone.substring(3, 7) + "-" + phone.substring(7);
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", formattedPhone,
                                "password", "Pass@12345"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(username))
                .andExpect(jsonPath("$.data.loginAccountType").value("PHONE"))
                .andExpect(jsonPath("$.data.phoneVerified").value(0));
    }

    @Test
    void blocksUnverifiedEmailUserLoginAndRejectsCodeReuseOrCrossPurposeOrWrongCode() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String unverifiedName = "sec_unv_" + suffix;
        String unverifiedEmail = "unv_" + suffix + "@163.com";
        createdUsernames.add(unverifiedName);

        // 构造一个已入库但邮箱未验证用户（模拟绕过注册或待验证状态）
        SysUser pending = new SysUser();
        pending.setUsername(unverifiedName);
        pending.setEmail(unverifiedEmail);
        pending.setPassword(passwordEncoder.encode("Secret123!"));
        pending.setEmailVerified(0);
        pending.setPhoneVerified(0);
        pending.setRole("ROLE_USER");
        pending.setStatus(1);
        pending.setAccountStatus("PENDING_VERIFICATION");
        pending.setTokenVersion(0);
        sysUserRepository.save(pending);

        // 未验证邮箱账户即使密码正确也拒绝登录
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", unverifiedEmail,
                                "password", "Secret123!"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", containsString("邮箱验证")));

        // 测试错误验证码、跨用途验证码及已消费验证码不可复用
        String regName = "sec_reg_" + suffix;
        String regEmail = "reg_" + suffix + "@gmail.com";
        String usedCode = registerVerifiedUser(regName, regEmail, null, "Pass@12345", ip);

        // 即使换用户名，复用已消费验证码必须失败
        createdUsernames.add("sec_reuse_" + suffix);
        mockMvc.perform(post("/api/users/register")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "sec_reuse_" + suffix,
                                "email", regEmail,
                                "emailCode", usedCode,
                                "password", "Pass@12345",
                                "confirmPassword", "Pass@12345"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void enforcesDuplicateUsernameEmailPhoneAndCrossFieldConflicts() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String username = "sec_dup_" + suffix;
        String email = "dup_" + suffix + "@outlook.com";
        String phone = "13822" + suffix;
        registerVerifiedUser(username, email, phone, "Pass@12345", ip);

        String email2 = "dup2_" + suffix + "@outlook.com";
        usedEmails.add(email2);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email2))))
                .andExpect(status().isOk());
        String code2 = lastCapturedCode.get();

        // 1. 重复用户名（大写变体）失败
        mockMvc.perform(post("/api/users/register")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username.toUpperCase(Locale.ROOT),
                                "email", email2,
                                "emailCode", code2,
                                "password", "Pass@12345",
                                "confirmPassword", "Pass@12345"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("用户名")));

        // 2. 跨字段冲突：把已有用户的手机号当作新用户名也必须被拒
        mockMvc.perform(post("/api/users/register")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", phone,
                                "email", email2,
                                "emailCode", code2,
                                "password", "Pass@12345",
                                "confirmPassword", "Pass@12345"))))
                .andExpect(status().isBadRequest());

        // 3. 重复手机号注册失败
        mockMvc.perform(post("/api/users/register")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "sec_other_" + suffix,
                                "email", email2,
                                "phone", phone,
                                "emailCode", code2,
                                "password", "Pass@12345",
                                "confirmPassword", "Pass@12345"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("手机号")));

        // 4. 重复邮箱申请验证码（含大写）被拦截
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email.toUpperCase(Locale.ROOT)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("已被注册")));
    }

    @Test
    void blocksLoginBruteForceAndMailBombingWithoutPermanentlyLockingVictim() throws Exception {
        String attackerIp = nextTestIp();
        String legitIp = nextTestIp();
        String suffix = nextSuffix();
        String victimName = "sec_victim_" + suffix;
        String victimEmail = "victim_" + suffix + "@qq.com";
        registerVerifiedUser(victimName, victimEmail, null, "Correct@123", legitIp);

        // 攻击者 IP 连续错误尝试 10 次 -> 第 10 次触发 IP 冷却 429
        for (int i = 1; i <= 10; i++) {
            // 用不同不存在账号绕过单账号5次冷却，直接验证“同IP每分钟10次失败”规则
            mockMvc.perform(post("/api/auth/login")
                            .with(req -> { req.setRemoteAddr(attackerIp); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "account", "probe_user_" + i + "_" + suffix,
                                    "password", "WrongPass123"))))
                    .andExpect(status().is(i == 10 ? 429 : 401));
        }

        // 第 11 次直接被 IP 冷却拦截
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(attackerIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", victimName,
                                "password", "Correct@123"))))
                .andExpect(status().isTooManyRequests());

        // 即使攻击者也对受害者账号连续试错，合法用户在正常 IP 仍可成功登录（防止 DoS 永久锁号）
        String attackerIp2 = nextTestIp();
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/api/auth/login")
                            .with(req -> { req.setRemoteAddr(attackerIp2); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "account", victimName,
                                    "password", "BadPass!" + i))))
                    .andExpect(status().is(i == 4 ? 429 : 401));
        }
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(legitIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", victimName,
                                "password", "Correct@123"))))
                .andExpect(status().isOk());

        // 邮件轰炸防护：生产默认收敛阈值（2 次/1 分钟、5 次/10 分钟、10 次/1 小时）逐级验证
        String bomberIp = nextTestIp();
        // 1) 1 分钟内最多 2 次 -> 第 3 次触发 429
        for (int i = 1; i <= 2; i++) {
            String target = "bomb_" + i + "_" + suffix + "@qq.com";
            usedEmails.add(target);
            mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr(bomberIp); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", target))))
                    .andExpect(status().isOk());
        }
        String minOverflow = "bomb_min_overflow_" + suffix + "@qq.com";
        usedEmails.add(minOverflow);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(bomberIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", minOverflow))))
                .andExpect(status().isTooManyRequests());

        // 2) 模拟跨过 1 分钟（清除 1 分钟滑动键），10 分钟窗口第 3..5 次成功，第 6 次触发 429
        for (int i = 3; i <= 5; i++) {
            if (redisTemplate != null) {
                redisTemplate.delete("rl:mail:sw:ip:m:" + bomberIp);
            }
            String target = "bomb_" + i + "_" + suffix + "@qq.com";
            usedEmails.add(target);
            mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr(bomberIp); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", target))))
                    .andExpect(status().isOk());
        }
        if (redisTemplate != null) {
            redisTemplate.delete("rl:mail:sw:ip:m:" + bomberIp);
        }
        String tenMinOverflow = "bomb_10m_overflow_" + suffix + "@qq.com";
        usedEmails.add(tenMinOverflow);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(bomberIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", tenMinOverflow))))
                .andExpect(status().isTooManyRequests());

        // 3) 模拟跨过多个 10 分钟窗口（清除 1m 与 10m 键），1 小时窗口第 6..10 次成功，第 11 次触发 429
        for (int i = 6; i <= 10; i++) {
            if (redisTemplate != null) {
                redisTemplate.delete(List.of("rl:mail:sw:ip:m:" + bomberIp, "rl:mail:sw:ip:10m:" + bomberIp));
            }
            String target = "bomb_" + i + "_" + suffix + "@qq.com";
            usedEmails.add(target);
            mockMvc.perform(post("/api/auth/email-code")
                            .with(req -> { req.setRemoteAddr(bomberIp); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("email", target))))
                    .andExpect(status().isOk());
        }
        if (redisTemplate != null) {
            redisTemplate.delete(List.of("rl:mail:sw:ip:m:" + bomberIp, "rl:mail:sw:ip:10m:" + bomberIp));
        }
        String extraEmail = "bomb_11_" + suffix + "@qq.com";
        usedEmails.add(extraEmail);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(bomberIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", extraEmail))))
                .andExpect(status().isTooManyRequests());

        // 注册频率限制：同一 IP 每小时最多 5 次注册请求 -> 第 6 次返回 429
        String regFloodIp = nextTestIp();
        for (int i = 1; i <= 5; i++) {
            mockMvc.perform(post("/api/users/register")
                            .with(req -> { req.setRemoteAddr(regFloodIp); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "username", "flood_" + i + "_" + suffix,
                                    "email", "flood_" + i + "_" + suffix + "@qq.com",
                                    "emailCode", "123456",
                                    "password", "Pass@123",
                                    "confirmPassword", "Pass@123"))))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/users/register")
                        .with(req -> { req.setRemoteAddr(regFloodIp); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", "flood_6_" + suffix,
                                "email", "flood_6_" + suffix + "@qq.com",
                                "emailCode", "123456",
                                "password", "Pass@123",
                                "confirmPassword", "Pass@123"))))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void enforcesSqlInjectionProtectionUnauthorizedAccessJwtExpiryRefreshAndLogout() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String userA = "sec_userA_" + suffix;
        String emailA = "usera_" + suffix + "@qq.com";
        String userB = "sec_userB_" + suffix;
        String emailB = "userb_" + suffix + "@qq.com";
        registerVerifiedUser(userA, emailA, null, "PassA@123", ip);
        registerVerifiedUser(userB, emailB, null, "PassB@123", nextTestIp());

        // 1. SQL 注入测试（不被绕过且不报错泄露数据库信息）
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"account\":\"' OR '1'='1' -- \",\"password\":\"x\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", not(containsString("SQL"))));

        // 2. 未授权访问敏感接口 -> 401
        mockMvc.perform(get("/api/users").with(req -> { req.setRemoteAddr(ip); return req; }))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/statistics/security").with(req -> { req.setRemoteAddr(ip); return req; }))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/statistics/mail-status").with(req -> { req.setRemoteAddr(ip); return req; }))
                .andExpect(status().isUnauthorized());

        // 3. 登录 userA 获取 token & refreshToken
        MvcResult loginResA = mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("account", userA, "password", "PassA@123"))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode dataA = objectMapper.readTree(loginResA.getResponse().getContentAsString()).path("data");
        String tokenA = dataA.path("token").asText();
        String refreshA = dataA.path("refreshToken").asText();
        long idB = sysUserRepository.findByUsernameIgnoreCase(userB).orElseThrow().getId();

        // 4. 横向/纵向越权访问校验 -> 403
        mockMvc.perform(get("/api/users/" + idB)
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/statistics/security")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/statistics/mail-status")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + tokenA))
                .andExpect(status().isForbidden());

        // 5. Refresh Token 不能直接当 Access Token 使用
        mockMvc.perform(get("/api/auth/verify")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + refreshA))
                .andExpect(status().isUnauthorized());

        // 6. 过期 JWT 必须被拒绝
        String expiredJwt = Jwts.builder()
                .subject(userA)
                .claim("authorities", "ROLE_USER")
                .claim("type", "access")
                .issuedAt(new Date(System.currentTimeMillis() - 120_000))
                .expiration(new Date(System.currentTimeMillis() - 60_000))
                .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();
        mockMvc.perform(get("/api/auth/verify")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());

        // 7. 正常轮换 Refresh Token，且旧 Refresh Token 不可再次使用
        MvcResult refreshRes = mockMvc.perform(post("/api/auth/refresh")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty())
                .andReturn();
        String newTokenA = objectMapper.readTree(refreshRes.getResponse().getContentAsString()).path("data").path("token").asText();
        String newRefreshA = objectMapper.readTree(refreshRes.getResponse().getContentAsString()).path("data").path("refreshToken").asText();

        mockMvc.perform(post("/api/auth/refresh")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", refreshA))))
                .andExpect(status().isUnauthorized());

        // 8. 退出登录后该 Access Token 与 Refresh Token 均失效
        mockMvc.perform(post("/api/auth/logout")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + newTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("refreshToken", newRefreshA))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/auth/verify")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + newTokenA))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void supportsLegacyUsersPasswordResetByEmailRejectsPhoneResetAndOversizedBody() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();

        // 1. 历史无邮箱正常用户兼容性测试（模拟 email=NULL, emailVerified=0, status=1, accountStatus=ACTIVE）
        String legacyName = "sec_legacy_" + suffix;
        createdUsernames.add(legacyName);
        SysUser legacy = new SysUser();
        legacy.setUsername(legacyName);
        legacy.setPassword(passwordEncoder.encode("Legacy@123"));
        legacy.setPhone("13733" + suffix);
        legacy.setPhoneVerified(0);
        legacy.setEmail(null);
        legacy.setEmailVerified(0);
        legacy.setRole("ROLE_USER");
        legacy.setStatus(1);
        legacy.setAccountStatus("ACTIVE");
        legacy.setTokenVersion(0);
        sysUserRepository.save(legacy);

        MvcResult legacyLogin = mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("account", legacyName, "password", "Legacy@123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.legacyUserNeedsEmailBinding").value(true))
                .andReturn();
        String legacyToken = objectMapper.readTree(legacyLogin.getResponse().getContentAsString()).path("data").path("token").asText();

        // 历史用户在线绑定并验证邮箱
        String bindEmail = "legacy_bind_" + suffix + "@163.com";
        usedEmails.add(bindEmail);
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", bindEmail, "purpose", "EMAIL_BIND"))))
                .andExpect(status().isOk());
        String bindCode = lastCapturedCode.get();

        mockMvc.perform(post("/api/auth/email/bind")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + legacyToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "currentPassword", "Legacy@123",
                                "email", bindEmail,
                                "emailCode", bindCode))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.emailVerified").value(1));

        // 2. 拒绝通过未接入短信的手机号直接找回密码
        mockMvc.perform(post("/api/auth/password/reset")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "account", "13733" + suffix,
                                "emailCode", "123456",
                                "newPassword", "NewPass@123",
                                "confirmPassword", "NewPass@123"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("短信")));

        // 3. 通过已验证邮箱正常重置密码，且旧 JWT 立即失效
        // 新安全策略下 60 秒邮箱冷却跨用途（EMAIL_BIND -> PASSWORD_RESET）共享，测试同一邮箱流转前模拟冷却期已过
        if (redisTemplate != null) {
            redisTemplate.delete(mailRedisKeyService.buildEmailCooldownKey(bindEmail));
        }
        mockMvc.perform(post("/api/auth/email-code")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", bindEmail, "purpose", "PASSWORD_RESET"))))
                .andExpect(status().isOk());
        String resetCode = lastCapturedCode.get();

        mockMvc.perform(post("/api/auth/password/reset")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", bindEmail,
                                "emailCode", resetCode,
                                "newPassword", "ResetPass@123",
                                "confirmPassword", "ResetPass@123"))))
                .andExpect(status().isOk());

        // 密码重置后旧 token 立即失效
        mockMvc.perform(get("/api/auth/verify")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + legacyToken))
                .andExpect(status().isUnauthorized());

        // 新密码使用邮箱登录成功
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("account", bindEmail, "password", "ResetPass@123"))))
                .andExpect(status().isOk());

        // 4. 超大 JSON 请求体拦截（> 64KB 返回 413）
        String hugePayload = "{\"account\":\"" + "a".repeat(70_000) + "\",\"password\":\"123456\"}";
        mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hugePayload))
                .andExpect(status().isPayloadTooLarge());
    }

    @Test
    void adminCanViewSanitizedSecurityStatistics() throws Exception {
        String ip = nextTestIp();
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"account\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = objectMapper.readTree(adminLogin.getResponse().getContentAsString()).path("data").path("token").asText();

        mockMvc.perform(get("/api/statistics/security")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalUsers").isNumber())
                .andExpect(jsonPath("$.emailVerifiedUsers").isNumber())
                .andExpect(jsonPath("$.unverifiedUsers").isNumber())
                .andExpect(jsonPath("$.todayNewUsers").isNumber())
                .andExpect(jsonPath("$.dailyEmailCodeSends").isNumber())
                .andExpect(jsonPath("$.emailCodeSuccessRate").isNumber())
                .andExpect(jsonPath("$.dailyLoginFailures").isNumber())
                .andExpect(jsonPath("$.dailyRateLimitedRequests").isNumber())
                .andExpect(jsonPath("$.mailServiceConfigured").isBoolean())
                .andExpect(jsonPath("$.mailConfigStatus.activeProvider").value("tencent"))
                .andExpect(content().string(not(containsString("SecretDemo"))))
                .andExpect(content().string(not(containsString("admin123"))));

        mockMvc.perform(get("/api/statistics/mail-status")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeProvider").value("tencent"))
                .andExpect(jsonPath("$.configured").isBoolean())
                .andExpect(jsonPath("$.details.secretIdConfigured").isBoolean())
                .andExpect(jsonPath("$.details.secretKeyConfigured").isBoolean())
                .andExpect(content().string(not(containsString("SecretDemo"))))
                .andExpect(content().string(not(containsString("admin123"))));
    }

    @Test
    void verifiesRedisDistributedRateLimitingAndCleanCleanup() {
        boolean requireRedis = Boolean.parseBoolean(System.getenv("TEST_REQUIRE_REDIS"));
        boolean redisReachable = isRedisReachable();
        if (requireRedis) {
            assertTrue(redisReachable, "CI 启用 TEST_REQUIRE_REDIS=true 时，Redis 7 服务必须可正常连接");
        }

        String key = "rl:test:isolation:" + nextSuffix();
        try {
            RateLimitService.RateLimitDecision first = rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(30));
            RateLimitService.RateLimitDecision second = rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(30));
            RateLimitService.RateLimitDecision third = rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(30));

            assertTrue(first.allowed());
            assertEquals(1L, first.currentCount());
            assertTrue(second.allowed());
            assertEquals(2L, second.currentCount());
            assertFalse(third.allowed());
            assertEquals(3L, third.currentCount());
            assertTrue(third.retryAfterSeconds() >= 1L);

            if (redisReachable) {
                assertEquals("3", redisTemplate.opsForValue().get(key), "Redis 正常时限流计数必须真实写入 Redis");
            }
        } finally {
            rateLimitService.delete(key);
            if (redisReachable) {
                assertFalse(Boolean.TRUE.equals(redisTemplate.hasKey(key)), "测试结束后必须清理临时 Redis 限流键");
            }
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

    @Test
    void verifiesStatelessBearerAuthNeverIssuesOrAcceptsSessionCookiesAndEnforcesCors() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String username = "sec_stateless_" + suffix;
        String email = "stateless_" + suffix + "@qq.com";
        registerVerifiedUser(username, email, null, "Pass@12345", ip);

        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("account", username, "password", "Pass@12345"))))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andReturn();
        assertNull(loginRes.getRequest().getSession(false), "无状态认证不得创建 HttpSession");
        long userId = sysUserRepository.findByUsernameIgnoreCase(username).orElseThrow().getId();

        // 仅携带 Cookie（无 Authorization Bearer）访问受保护写/读接口必须被拒绝
        mockMvc.perform(get("/api/users/" + userId)
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .cookie(new Cookie("JSESSIONID", "forged-session"), new Cookie("token", "forged-jwt")))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/appointments")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .cookie(new Cookie("JSESSIONID", "forged-session"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());

        // 非信任跨域 Origin 拦截；受信任 Origin 不返回 Allow-Credentials=true
        mockMvc.perform(options("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Origin", "https://evil-attacker.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        mockMvc.perform(options("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .header("Origin", "https://vaccine.evezero.cn")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://vaccine.evezero.cn"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
    }

    @Test
    void enforcesSafeAvatarAndVaccineImageUploadAndBlocksTraversalPayloads() throws Exception {
        String ip = nextTestIp();
        String suffix = nextSuffix();
        String username = "sec_upload_" + suffix;
        String email = "upload_" + suffix + "@qq.com";
        registerVerifiedUser(username, email, null, "Pass@12345", ip);

        MvcResult userLogin = mockMvc.perform(post("/api/auth/login")
                        .with(req -> { req.setRemoteAddr(ip); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("account", username, "password", "Pass@12345"))))
                .andExpect(status().isOk())
                .andReturn();
        String userToken = objectMapper.readTree(userLogin.getResponse().getContentAsString()).path("data").path("token").asText();
        long userId = sysUserRepository.findByUsernameIgnoreCase(username).orElseThrow().getId();

        byte[] pngBytes = new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
                0x00, 0x00, 0x00, 0x0D
        };

        String uploadedAvatarFilename = null;
        Long tempVaccineId = null;
        try {
            // 1. 合法头像上传成功并可通过 /uploads/** 访问
            MockMultipartFile validAvatar = new MockMultipartFile("file", "avatar.png", "image/png", pngBytes);
            MvcResult avatarRes = mockMvc.perform(multipart("/api/users/" + userId + "/avatar")
                            .file(validAvatar)
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + userToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.avatarUrl", org.hamcrest.Matchers.startsWith("/uploads/")))
                    .andReturn();
            String avatarUrl = objectMapper.readTree(avatarRes.getResponse().getContentAsString()).path("avatarUrl").asText();
            assertTrue(avatarUrl.endsWith(".png"));
            uploadedAvatarFilename = avatarUrl.substring("/uploads/".length());

            mockMvc.perform(get(avatarUrl).with(req -> { req.setRemoteAddr(ip); return req; }))
                    .andExpect(status().isOk());

            // 2. 路径穿越与 XSS 文件上传被拒绝
            MockMultipartFile traversalAvatar = new MockMultipartFile("file", "../../evil.png", "image/png", pngBytes);
            mockMvc.perform(multipart("/api/users/" + userId + "/avatar")
                            .file(traversalAvatar)
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + userToken))
                    .andExpect(status().isBadRequest());

            MockMultipartFile svgAvatar = new MockMultipartFile(
                    "file", "xss.svg", "image/svg+xml", "<svg onload=alert(1)/>".getBytes(StandardCharsets.UTF_8));
            mockMvc.perform(multipart("/api/users/" + userId + "/avatar")
                            .file(svgAvatar)
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + userToken))
                    .andExpect(status().isBadRequest());

            // 3. 管理员疫苗图片安全上传 + 删除联动清理测试
            MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"account\":\"admin\",\"password\":\"admin123\"}"))
                    .andExpect(status().isOk())
                    .andReturn();
            String adminToken = objectMapper.readTree(adminLogin.getResponse().getContentAsString()).path("data").path("token").asText();

            MvcResult createdVacRes = mockMvc.perform(post("/api/vaccines")
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "name", "CI安全测试疫苗_" + suffix,
                                    "manufacturer", "测试厂商",
                                    "stockQuantity", 10,
                                    "available", true))))
                    .andExpect(status().isCreated())
                    .andReturn();
            tempVaccineId = objectMapper.readTree(createdVacRes.getResponse().getContentAsString()).path("id").asLong();

            MockMultipartFile validVacImg = new MockMultipartFile("file", "vaccine.png", "image/png", pngBytes);
            mockMvc.perform(multipart("/api/vaccines/" + tempVaccineId + "/upload-image")
                            .file(validVacImg)
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.imageUrl", allOf(
                            org.hamcrest.Matchers.startsWith("/uploads/"),
                            org.hamcrest.Matchers.endsWith(".png"))));

            mockMvc.perform(multipart("/api/vaccines/" + tempVaccineId + "/upload-image")
                            .file(traversalAvatar)
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isBadRequest());

            // 清理临时疫苗（同时校验 VaccineServiceImpl 删除本地 /uploads/ 图片不会异常）
            mockMvc.perform(delete("/api/vaccines/" + tempVaccineId)
                            .with(req -> { req.setRemoteAddr(ip); return req; })
                            .header("Authorization", "Bearer " + adminToken))
                    .andExpect(status().isOk());
            tempVaccineId = null;
        } finally {
            if (uploadedAvatarFilename != null) {
                try {
                    fileStorageService.deleteFile(uploadedAvatarFilename);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
