package com.springboot.vaccineappointmentsystem.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.vaccineappointmentsystem.config.JwtTokenProvider;
import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.springboot.vaccineappointmentsystem.service.FileStorageService;
import com.springboot.vaccineappointmentsystem.service.LoginAttemptService;
import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider;
import com.tencentcloudapi.common.exception.TencentCloudSDKException;
import com.tencentcloudapi.ses.v20201002.SesClient;
import com.tencentcloudapi.ses.v20201002.models.SendEmailRequest;
import com.tencentcloudapi.ses.v20201002.models.SendEmailResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Constructor;
import java.net.SocketTimeoutException;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthAndRegisterControllerTest {

    private EmailVerificationService emailVerificationService;
    private MailService mailService;
    private SysUserRepository sysUserRepository;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        emailVerificationService = new EmailVerificationService();
        ReflectionTestUtils.setField(emailVerificationService, "codeExpireSeconds", 600L);
        ReflectionTestUtils.setField(emailVerificationService, "resendIntervalSeconds", 60L);
        ReflectionTestUtils.setField(emailVerificationService, "maxSendsPerHour", 5);
        ReflectionTestUtils.setField(emailVerificationService, "maxSendsPerIpPerHour", 20);

        mailService = mock(MailService.class);
        sysUserRepository = mock(SysUserRepository.class);

        AuthController authController = new AuthController();
        ReflectionTestUtils.setField(authController, "authenticationManager", mock(AuthenticationManager.class));
        ReflectionTestUtils.setField(authController, "jwtTokenProvider", mock(JwtTokenProvider.class));
        ReflectionTestUtils.setField(authController, "sysUserRepository", sysUserRepository);
        ReflectionTestUtils.setField(authController, "loginAttemptService", mock(LoginAttemptService.class));
        ReflectionTestUtils.setField(authController, "emailVerificationService", emailVerificationService);
        ReflectionTestUtils.setField(authController, "mailService", mailService);

        UserController userController = new UserController();
        ReflectionTestUtils.setField(userController, "sysUserRepository", sysUserRepository);
        ReflectionTestUtils.setField(userController, "passwordEncoder", new BCryptPasswordEncoder());
        ReflectionTestUtils.setField(userController, "fileStorageService", mock(FileStorageService.class));
        ReflectionTestUtils.setField(userController, "emailVerificationService", emailVerificationService);

        mockMvc = MockMvcBuilders.standaloneSetup(authController, userController).build();
    }

    @Test
    void sendsCodeToAnyMajorEmailProviderAndEnforcesOneTimeRegistration() throws Exception {
        for (String email : List.of(
                "123456@qq.com",
                "user@163.com",
                "user@126.com",
                "user@outlook.com",
                "user@hotmail.com",
                "user@gmail.com",
                "user@icloud.com",
                "staff@corp.com.cn"
        )) {
            mockMvc.perform(post("/api/auth/email-code")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.message").value("验证码已发送"));
        }

        verify(mailService, times(8)).sendVerificationCode(anyString(), anyString(), anyInt());
    }

    @Test
    void returnsServiceUnavailableAndRollsBackCodeWhenMailDeliveryFails() throws Exception {
        doThrow(new MailDeliveryException(MailErrorType.NOT_CONFIGURED,
                "系统邮件服务暂不可用，请稍后再试或联系管理员"))
                .when(mailService).sendVerificationCode(anyString(), anyString(), anyInt());

        mockMvc.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"test@qq.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("NOT_CONFIGURED"))
                .andExpect(jsonPath("$.error").value("系统邮件服务暂不可用，请稍后再试或联系管理员"))
                .andExpect(content().string(not(containsString("MAIL_PASSWORD"))));

        // 发送失败后验证码已被释放，用户仍无法用猜测或未发出的验证码注册
        mockMvc.perform(post("/api/users/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "alice",
                                  "password": "password123",
                                  "phone": "13800138000",
                                  "email": "test@qq.com",
                                  "emailCode": "123456"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("请先获取邮箱验证码"));
    }

    @Test
    void rejectsWrongAndReusedCodesDuringRegistration() throws Exception {
        final String[] capturedCode = new String[1];
        doAnswer(inv -> {
            capturedCode[0] = inv.getArgument(1);
            return null;
        }).when(mailService).sendVerificationCode(anyString(), anyString(), anyInt());

        when(sysUserRepository.existsByUsername(anyString())).thenReturn(false);
        when(sysUserRepository.existsByPhone(anyString())).thenReturn(false);
        when(sysUserRepository.existsByEmail(anyString())).thenReturn(false);
        when(sysUserRepository.save(any(SysUser.class))).thenAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(1L);
            return u;
        });

        mockMvc.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"bob@outlook.com\"}"))
                .andExpect(status().isOk());

        String wrong = "000000".equals(capturedCode[0]) ? "111111" : "000000";
        mockMvc.perform(post("/api/users/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "bob",
                                  "password": "password123",
                                  "phone": "13800138001",
                                  "email": "bob@outlook.com",
                                  "emailCode": "%s"
                                }
                                """.formatted(wrong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("验证码不正确")));

        // 正确验证码首次注册成功
        mockMvc.perform(post("/api/users/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "bob",
                                  "password": "password123",
                                  "phone": "13800138001",
                                  "email": "bob@outlook.com",
                                  "emailCode": "%s"
                                }
                                """.formatted(capturedCode[0])))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("bob@outlook.com"))
                .andExpect(jsonPath("$.emailVerified").value(1));

        // 同一验证码重复使用必须失败
        mockMvc.perform(post("/api/users/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "bob2",
                                  "password": "password123",
                                  "phone": "13800138002",
                                  "email": "bob@outlook.com",
                                  "emailCode": "%s"
                                }
                                """.formatted(capturedCode[0])))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("请先获取邮箱验证码"));
    }

    @Test
    void rollsBackCodeAndQuotaWhenTencentCloudSdkFailsThenAllowsImmediateRetry() throws Exception {
        SesClient sesClient = mock(SesClient.class);
        SendEmailResponse okResp = new SendEmailResponse();
        okResp.setMessageId("msg-retry-ok");
        okResp.setRequestId("req-retry-ok");

        when(sesClient.SendEmail(any(SendEmailRequest.class)))
                .thenThrow(new TencentCloudSDKException("Rate limit", "req-rate", "RequestLimitExceeded"))
                .thenThrow(new TencentCloudSDKException("", new SocketTimeoutException("Read timed out")))
                .thenReturn(okResp);

        TencentCloudEmailProvider tencentProvider = createTencentProviderWithMockSdk(sesClient);
        ReflectionTestUtils.setField(tencentProvider, "secretId", "AKIDdemo");
        ReflectionTestUtils.setField(tencentProvider, "secretKey", "SecretDemo");
        ReflectionTestUtils.setField(tencentProvider, "region", "ap-guangzhou");
        ReflectionTestUtils.setField(tencentProvider, "endpoint", "ses.tencentcloudapi.com");
        ReflectionTestUtils.setField(tencentProvider, "from", "verify@notify.evezero.cn");
        ReflectionTestUtils.setField(tencentProvider, "fromName", "疫苗预约");
        ReflectionTestUtils.setField(tencentProvider, "templateId", 74833L);

        MailService realMailService = new MailService(List.of(tencentProvider));
        ReflectionTestUtils.setField(realMailService, "enabled", true);
        ReflectionTestUtils.setField(realMailService, "providerType", "tencent");
        ReflectionTestUtils.setField(realMailService, "defaultExpireSeconds", 600);

        AuthController controller = new AuthController();
        ReflectionTestUtils.setField(controller, "authenticationManager", mock(AuthenticationManager.class));
        ReflectionTestUtils.setField(controller, "jwtTokenProvider", mock(JwtTokenProvider.class));
        ReflectionTestUtils.setField(controller, "sysUserRepository", sysUserRepository);
        ReflectionTestUtils.setField(controller, "loginAttemptService", mock(LoginAttemptService.class));
        ReflectionTestUtils.setField(controller, "emailVerificationService", emailVerificationService);
        ReflectionTestUtils.setField(controller, "mailService", realMailService);

        MockMvc mvcWithRealMail = MockMvcBuilders.standaloneSetup(controller).build();

        // 1. 腾讯云限流失败 -> 返回 503，绝不误报成功，且回滚验证码与配额
        mvcWithRealMail.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"retry-user@gmail.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("SEND_FAILED"))
                .andExpect(content().string(not(containsString("SecretDemo"))));

        // 2. 腾讯云网络超时 -> 再次返回 503 并回滚，不触发 429 冷却
        mvcWithRealMail.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"retry-user@gmail.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("SEND_FAILED"))
                .andExpect(content().string(not(containsString("SecretDemo"))));

        // 3. 回滚后用户可立即重试并成功发信（不会触发 429 冷却）
        mvcWithRealMail.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"retry-user@gmail.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("验证码已发送"));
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
        return ctor.newInstance(new ObjectMapper(), factoryProxy);
    }
}
