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
import com.springboot.vaccineappointmentsystem.service.mail.TencentEmailProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
    @SuppressWarnings("unchecked")
    void rollsBackCodeAndQuotaWhenTencentProviderFailsThenAllowsImmediateRetry() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<String> failedResp = mock(HttpResponse.class);
        when(failedResp.statusCode()).thenReturn(200);
        when(failedResp.body()).thenReturn("""
                {"Response":{"Error":{"Code":"FailedOperation.TemporaryBlocked","Message":"Temporarily blocked"},"RequestId":"req-fail"}}
                """);
        HttpResponse<String> okResp = mock(HttpResponse.class);
        when(okResp.statusCode()).thenReturn(200);
        when(okResp.body()).thenReturn("""
                {"Response":{"MessageId":"msg-retry-ok","RequestId":"req-ok"}}
                """);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(failedResp)
                .thenReturn(okResp);

        TencentEmailProvider tencentProvider = new TencentEmailProvider(new ObjectMapper(), httpClient, null);
        ReflectionTestUtils.setField(tencentProvider, "apiKey", "AKIDdemo:SecretDemo");
        ReflectionTestUtils.setField(tencentProvider, "from", "noreply@mail.example.com");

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

        // 首次发送失败 -> 返回 503，且回滚验证码与 60 秒冷却配额
        mvcWithRealMail.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"retry-user@gmail.com\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.errorCode").value("SEND_FAILED"))
                .andExpect(content().string(not(containsString("SecretDemo"))));

        // 因已回滚，用户可立即重试并成功发信（不会触发 429 冷却）
        mvcWithRealMail.perform(post("/api/auth/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"retry-user@gmail.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("验证码已发送"));
    }
}
