package com.springboot.vaccineappointmentsystem.controller;

import com.springboot.vaccineappointmentsystem.config.JwtTokenProvider;
import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.service.AuthAccountLookupService;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService.VerificationPurpose;
import com.springboot.vaccineappointmentsystem.service.LoginAttemptService;
import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.TokenSessionService;
import com.springboot.vaccineappointmentsystem.service.mail.MailDeliveryException;
import com.springboot.vaccineappointmentsystem.service.mail.MailErrorType;
import com.springboot.vaccineappointmentsystem.service.security.ClientIpResolver;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import com.springboot.vaccineappointmentsystem.service.security.TurnstileVerificationService;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    /** 固定合法 BCrypt 哈希，用于在账号不存在时执行等价耗时校验，避免时序侧信道枚举账号 */
    private static final String DUMMY_BCRYPT_HASH =
            "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi5oL6V5Y1y1JZQ5l2hH4N4iI6eB0fC";

    @Autowired(required = false)
    private AuthenticationManager authenticationManager;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private SysUserRepository sysUserRepository;

    @Autowired
    private LoginAttemptService loginAttemptService;

    @Autowired
    private EmailVerificationService emailVerificationService;

    @Autowired
    private MailService mailService;

    @Autowired(required = false)
    private PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    @Autowired(required = false)
    private AuthAccountLookupService accountLookupService;

    @Autowired(required = false)
    private ClientIpResolver clientIpResolver;

    @Autowired(required = false)
    private RateLimitService rateLimitService;

    @Autowired(required = false)
    private TurnstileVerificationService turnstileVerificationService;

    @Autowired(required = false)
    private SecurityAuditService securityAuditService;

    @Autowired(required = false)
    private TokenSessionService tokenSessionService;

    @Autowired(required = false)
    private SecurityProperties securityProperties;

    public static class LoginRequest {
        private String account;
        private String username;
        private String password;
        private String turnstileToken;
        private String deviceId;

        public String getAccount() {
            return account;
        }

        public void setAccount(String account) {
            this.account = account;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getEffectiveAccount() {
            if (account != null && !account.isBlank()) {
                return account;
            }
            return username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getTurnstileToken() {
            return turnstileToken;
        }

        public void setTurnstileToken(String turnstileToken) {
            this.turnstileToken = turnstileToken;
        }

        public String getDeviceId() {
            return deviceId;
        }

        public void setDeviceId(String deviceId) {
            this.deviceId = deviceId;
        }
    }

    /**
     * 获取前端所需的公开人机验证安全配置（绝不返回 SecretKey）。
     */
    @GetMapping("/security-config")
    public ResponseEntity<?> getSecurityConfig() {
        Map<String, Object> config = new LinkedHashMap<>();
        boolean enabled = turnstileVerificationService != null && turnstileVerificationService.isConfiguredAndEnabled();
        config.put("turnstileEnabled", enabled);
        config.put("turnstileMode", turnstileVerificationService != null ? turnstileVerificationService.getMode() : "off");
        config.put("turnstileSiteKey", turnstileVerificationService != null ? turnstileVerificationService.getSiteKey() : "");
        return ResponseEntity.ok(config);
    }

    /**
     * 发送邮箱验证码（支持 REGISTER / PASSWORD_RESET / EMAIL_BIND / PHONE_CHANGE / LOGIN）。
     */
    @PostMapping("/email-code")
    public ResponseEntity<?> sendEmailCode(@RequestBody(required = false) Map<String, String> body,
                                           HttpServletRequest request) {
        String email = body == null ? null : body.get("email");
        String rawPurpose = body == null ? null : body.get("purpose");
        String turnstileToken = body == null ? null : body.get("turnstileToken");
        String deviceId = resolveDeviceId(body, request);
        String clientIp = resolveClientIp(request);

        Map<String, Object> error = new HashMap<>();
        VerificationPurpose purpose;
        try {
            purpose = VerificationPurpose.fromString(rawPurpose);
        } catch (IllegalArgumentException e) {
            error.put("error", "不支持的验证码用途");
            return ResponseEntity.badRequest().body(error);
        }

        if (email == null || email.isBlank()) {
            error.put("error", "请输入邮箱地址");
            return ResponseEntity.badRequest().body(error);
        }
        String normalized = EmailVerificationService.normalize(email);
        if (!EmailVerificationService.isValidEmail(normalized)) {
            error.put("error", "邮箱格式不正确，请填写真实可收信的邮箱");
            return ResponseEntity.badRequest().body(error);
        }

        if (turnstileVerificationService != null
                && turnstileVerificationService.isRequiredForEmailCode(clientIp, purpose.name())) {
            TurnstileVerificationService.VerificationOutcome outcome =
                    turnstileVerificationService.verify(turnstileToken, clientIp);
            if (!outcome.success()) {
                return captchaRequiredResponse(outcome.message());
            }
        }

        if (purpose == VerificationPurpose.REGISTER || purpose == VerificationPurpose.EMAIL_BIND) {
            boolean emailTaken = accountLookupService != null
                    ? accountLookupService.hasEmailConflict(normalized, -1L)
                    : sysUserRepository.existsByEmailIgnoreCase(normalized);
            if (emailTaken) {
                error.put("error", purpose == VerificationPurpose.REGISTER ? "该邮箱已被注册，请直接登录" : "该邮箱已被其他账号占用");
                return ResponseEntity.badRequest().body(error);
            }
        }

        EmailVerificationService.SendCodeResult result =
                emailVerificationService.createCode(purpose, normalized, clientIp, deviceId);
        if (!result.success()) {
            recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, normalized, null, false,
                    "email-code rate limited: " + purpose.name());
            error.put("error", result.message());
            if (result.retryAfterSeconds() > 0) {
                error.put("retryAfter", result.retryAfterSeconds());
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, String.valueOf(result.retryAfterSeconds()))
                        .body(error);
            }
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(error);
        }

        // 重置密码防邮箱枚举：仅当存在已验证且启用的对应账号时实际调用 SES 发信；否则不浪费额度且返回统一提示
        if (purpose == VerificationPurpose.PASSWORD_RESET) {
            Optional<SysUser> userOpt = sysUserRepository.findByEmailIgnoreCase(normalized);
            boolean canReset = userOpt.isPresent()
                    && userOpt.get().isEnabled()
                    && userOpt.get().getEmailVerified() != null
                    && userOpt.get().getEmailVerified() == 1;
            if (!canReset) {
                emailVerificationService.discard(purpose, normalized, clientIp, deviceId);
                return okEmailCodeResponse(normalized, result, "如果该邮箱已绑定有效账号，验证码已发送至邮箱");
            }
        }

        try {
            if (purpose == VerificationPurpose.REGISTER) {
                mailService.sendVerificationCode(normalized, result.code(), result.expireSeconds());
            } else {
                mailService.sendVerificationCode(purpose, normalized, result.code(), result.expireSeconds(), clientIp);
            }
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_SENT, clientIp, normalized, null, true,
                    "purpose=" + purpose.name());
        } catch (MailDeliveryException e) {
            emailVerificationService.discard(purpose, normalized, clientIp, deviceId);
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_FAIL, clientIp, normalized, null, false,
                    "purpose=" + purpose.name() + ",errorType=" + e.getErrorType().name());
            error.put("error", e.getMessage());
            error.put("errorCode", e.getErrorType().name());
            HttpStatus status = e.getErrorType() == MailErrorType.INVALID_ADDRESS
                    ? HttpStatus.BAD_REQUEST
                    : HttpStatus.SERVICE_UNAVAILABLE;
            return ResponseEntity.status(status).body(error);
        } catch (RuntimeException e) {
            emailVerificationService.discard(purpose, normalized, clientIp, deviceId);
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_FAIL, clientIp, normalized, null, false,
                    "purpose=" + purpose.name() + ",unexpected");
            log.error("发送邮箱验证码时出现未预期异常 to={}", EmailVerificationService.maskEmail(normalized), e);
            error.put("error", "系统邮件服务暂不可用，请稍后再试或联系管理员");
            error.put("errorCode", MailErrorType.SEND_FAILED.name());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(error);
        }

        return okEmailCodeResponse(normalized, result, "验证码已发送");
    }

    /**
     * 统一登录接口：支持 用户名 / 邮箱 / 手机号 三选一 + 密码。
     */
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) LoginRequest loginRequest,
                                   HttpServletRequest request) {
        String rawAccount = loginRequest == null ? null : loginRequest.getEffectiveAccount();
        String password = loginRequest == null ? null : loginRequest.getPassword();
        String turnstileToken = loginRequest == null ? null : loginRequest.getTurnstileToken();
        String clientIp = resolveClientIp(request);

        if (rawAccount == null || rawAccount.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "请输入用户名 / 邮箱 / 手机号"));
        }
        String trimmedAccount = rawAccount.trim();
        if (trimmedAccount.length() > 100) {
            return ResponseEntity.badRequest().body(Map.of("error", "账号长度超出限制"));
        }
        if (password == null || password.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "请输入密码"));
        }
        if (password.length() > 72) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "账号或密码错误"));
        }

        AuthAccountLookupService.LookupResult lookup = lookupUser(trimmedAccount);
        String lookupKey = lookup.normalizedAccount();

        Map<String, Object> blockResult = loginAttemptService.checkBlocked(clientIp, lookupKey);
        if (blockResult != null) {
            recordAudit(SecurityAuditService.EVENT_LOGIN_BLOCKED, clientIp, lookupKey, null, false,
                    "Login attempt blocked by cooldown");
            Object freezeSec = blockResult.get("freezeSeconds");
            ResponseEntity.BodyBuilder builder = ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS);
            if (freezeSec instanceof Number n && n.longValue() > 0) {
                builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(n.longValue()));
            }
            return builder.body(blockResult);
        }

        if (turnstileVerificationService != null
                && turnstileVerificationService.isRequiredForLogin(clientIp, lookupKey)) {
            TurnstileVerificationService.VerificationOutcome outcome =
                    turnstileVerificationService.verify(turnstileToken, clientIp);
            if (!outcome.success()) {
                return captchaRequiredResponse(outcome.message());
            }
        }

        Optional<SysUser> sysUserOpt = lookup.user();
        PasswordEncoder encoder = effectivePasswordEncoder();

        if (sysUserOpt.isEmpty()) {
            // 执行等价 BCrypt 计算以消除账号存在性时序侧信道
            encoder.matches(password, DUMMY_BCRYPT_HASH);
            Map<String, Object> fail = loginAttemptService.recordFailedAttempt(clientIp, lookupKey);
            recordAudit(SecurityAuditService.EVENT_LOGIN_FAIL, clientIp, lookupKey, null, false,
                    "Unknown account (" + lookup.detectedType().name() + ")");
            if (turnstileVerificationService != null
                    && turnstileVerificationService.isRequiredForLogin(clientIp, lookupKey)) {
                fail.put("captchaRequired", true);
                fail.put("turnstileSiteKey", turnstileVerificationService.getSiteKey());
            }
            HttpStatus status = Boolean.TRUE.equals(fail.get("frozen"))
                    ? HttpStatus.TOO_MANY_REQUESTS
                    : HttpStatus.UNAUTHORIZED;
            return ResponseEntity.status(status).body(fail);
        }

        SysUser sysUser = sysUserOpt.get();
        if (!encoder.matches(password, sysUser.getPassword())) {
            Map<String, Object> fail = loginAttemptService.recordFailedAttempt(clientIp, lookupKey);
            recordAudit(SecurityAuditService.EVENT_LOGIN_FAIL, clientIp, lookupKey, sysUser.getId(), false,
                    "Invalid password (" + lookup.detectedType().name() + ")");
            if (turnstileVerificationService != null
                    && turnstileVerificationService.isRequiredForLogin(clientIp, lookupKey)) {
                fail.put("captchaRequired", true);
                fail.put("turnstileSiteKey", turnstileVerificationService.getSiteKey());
            }
            HttpStatus status = Boolean.TRUE.equals(fail.get("frozen"))
                    ? HttpStatus.TOO_MANY_REQUESTS
                    : HttpStatus.UNAUTHORIZED;
            return ResponseEntity.status(status).body(fail);
        }

        // 密码正确后再校验账户状态与邮箱验证状态，防止未认证接口被用于枚举停用/未验证账户
        if (!sysUser.isEnabled()) {
            recordAudit(SecurityAuditService.EVENT_LOGIN_FAIL, clientIp, lookupKey, sysUser.getId(), false,
                    "Account disabled");
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "账户已被禁用，请联系管理员"));
        }

        if (sysUser.isEmailPendingVerification()) {
            recordAudit(SecurityAuditService.EVENT_LOGIN_FAIL, clientIp, lookupKey, sysUser.getId(), false,
                    "Email not verified");
            Map<String, Object> unverifiedResp = new HashMap<>();
            unverifiedResp.put("error", "该账号尚未完成邮箱验证，请先验证邮箱后再登录");
            unverifiedResp.put("emailVerified", 0);
            unverifiedResp.put("accountStatus", "PENDING_VERIFICATION");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(unverifiedResp);
        }

        // 登录成功
        Authentication authentication = new UsernamePasswordAuthenticationToken(
                sysUser, null, sysUser.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authentication);
        loginAttemptService.recordSuccess(clientIp, lookupKey);
        loginAttemptService.recordSuccess(clientIp, sysUser.getUsername());

        sysUser.setLastLoginAt(LocalDateTime.now());
        sysUser.setLastLoginIp(clientIp);
        if (sysUser.getAccountStatus() == null || sysUser.getAccountStatus().isBlank()) {
            sysUser.setAccountStatus("ACTIVE");
        }
        sysUserRepository.save(sysUser);

        String accessToken = jwtTokenProvider.generateAccessToken(sysUser);
        String refreshTokenId = UUID.randomUUID().toString();
        String refreshToken = jwtTokenProvider.generateRefreshToken(sysUser, refreshTokenId);
        if (tokenSessionService != null) {
            tokenSessionService.storeRefreshToken(
                    refreshTokenId, sysUser.getId(), refreshToken, jwtTokenProvider.getRefreshExpirationMs());
        }

        recordAudit(SecurityAuditService.EVENT_LOGIN_SUCCESS, clientIp, sysUser.getUsername(), sysUser.getId(), true,
                "loginType=" + lookup.detectedType().name());

        Map<String, Object> data = buildUserPayload(sysUser);
        data.put("token", accessToken);
        data.put("refreshToken", refreshToken);
        data.put("expiresIn", jwtTokenProvider.getAccessExpirationMs() / 1000);
        data.put("loginAccountType", lookup.detectedType().name());

        Map<String, Object> response = new HashMap<>();
        response.put("code", 200);
        response.put("message", "success");
        response.put("data", data);
        return ResponseEntity.ok(response);
    }

    /**
     * 刷新访问令牌（轮换一次性 refreshToken）。
     */
    @PostMapping("/refresh")
    public ResponseEntity<?> refreshToken(@RequestBody(required = false) Map<String, String> body) {
        String refreshToken = body == null ? null : body.get("refreshToken");
        if (refreshToken == null || refreshToken.isBlank() || !jwtTokenProvider.validateRefreshToken(refreshToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "登录凭证已过期，请重新登录"));
        }

        Claims claims = jwtTokenProvider.parseClaims(refreshToken);
        String jti = claims.getId();
        Number uidNum = claims.get("uid", Number.class);
        Integer claimVer = claims.get("ver", Integer.class);
        if (uidNum == null || jti == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "刷新令牌无效，请重新登录"));
        }

        long userId = uidNum.longValue();
        if (tokenSessionService != null && !tokenSessionService.consumeRefreshToken(jti, userId, refreshToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "刷新令牌已失效或已被使用，请重新登录"));
        }

        Optional<SysUser> userOpt = sysUserRepository.findById(userId);
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "用户不存在"));
        }
        SysUser user = userOpt.get();
        Integer currentVer = user.getTokenVersion() != null ? user.getTokenVersion() : 0;
        if (!user.isEnabled() || user.isEmailPendingVerification() || (claimVer != null && !claimVer.equals(currentVer))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "账号状态已变更，请重新登录"));
        }

        String newAccessToken = jwtTokenProvider.generateAccessToken(user);
        String newRefreshId = UUID.randomUUID().toString();
        String newRefreshToken = jwtTokenProvider.generateRefreshToken(user, newRefreshId);
        if (tokenSessionService != null) {
            tokenSessionService.storeRefreshToken(
                    newRefreshId, user.getId(), newRefreshToken, jwtTokenProvider.getRefreshExpirationMs());
        }

        Map<String, Object> data = new HashMap<>();
        data.put("token", newAccessToken);
        data.put("refreshToken", newRefreshToken);
        data.put("expiresIn", jwtTokenProvider.getAccessExpirationMs() / 1000);

        return ResponseEntity.ok(Map.of("code", 200, "message", "success", "data", data));
    }

    /**
     * 安全退出登录：吊销当前 Access Token 并移除 Refresh Token。
     */
    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestBody(required = false) Map<String, String> body,
                                    HttpServletRequest request) {
        if (tokenSessionService != null) {
            String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (authHeader != null && authHeader.startsWith("Bearer ")) {
                String token = authHeader.substring(7).trim();
                try {
                    if (jwtTokenProvider.validateToken(token)) {
                        Claims claims = jwtTokenProvider.parseClaims(token);
                        long remaining = claims.getExpiration() != null
                                ? claims.getExpiration().getTime() - System.currentTimeMillis()
                                : 0;
                        tokenSessionService.revokeAccessToken(claims.getId(), remaining);
                    }
                } catch (Exception ignored) {
                }
            }
            String refreshToken = body == null ? null : body.get("refreshToken");
            if (refreshToken != null && !refreshToken.isBlank()) {
                try {
                    if (jwtTokenProvider.validateRefreshToken(refreshToken)) {
                        Claims refreshClaims = jwtTokenProvider.parseClaims(refreshToken);
                        tokenSessionService.deleteRefreshToken(refreshClaims.getId());
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return ResponseEntity.ok(Map.of("code", 200, "message", "已安全退出"));
    }

    /**
     * 找回密码 / 重置密码（仅支持已验证邮箱 + 真实邮件验证码，未接入短信时严禁通过未验证手机号重置）。
     */
    @PostMapping("/password/reset")
    public ResponseEntity<?> resetPassword(@RequestBody(required = false) Map<String, String> body,
                                           HttpServletRequest request) {
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "请求体不能为空"));
        }
        String clientIp = resolveClientIp(request);
        String rawAccount = body.get("account");
        String emailInput = body.get("email");
        String emailCode = body.get("emailCode");
        String newPassword = body.get("newPassword");
        String confirmPassword = body.get("confirmPassword");
        String turnstileToken = body.get("turnstileToken");

        if (rateLimitService != null && rateLimitEnabled()) {
            int limit = securityProperties != null
                    ? securityProperties.getRateLimit().getPasswordResetIpPerHour()
                    : 10;
            RateLimitService.RateLimitDecision ipLimit =
                    rateLimitService.tryAcquire("rl:pwdreset:ip:h:" + clientIp, limit, Duration.ofHours(1));
            if (!ipLimit.allowed()) {
                recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, "password-reset", null, false,
                        "Password reset IP limit exceeded");
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, String.valueOf(ipLimit.retryAfterSeconds()))
                        .body(Map.of("error", "密码重置请求过于频繁，请稍后再试", "retryAfter", ipLimit.retryAfterSeconds()));
            }
        }

        if (turnstileVerificationService != null && turnstileVerificationService.isRequiredForPasswordReset(clientIp)) {
            TurnstileVerificationService.VerificationOutcome outcome =
                    turnstileVerificationService.verify(turnstileToken, clientIp);
            if (!outcome.success()) {
                return captchaRequiredResponse(outcome.message());
            }
        }

        // 若调用方试图通过手机号直接重置密码，因未接入短信验证，明确拒绝
        if ((emailInput == null || emailInput.isBlank()) && rawAccount != null && !rawAccount.isBlank()) {
            AccountIdentifierUtils.AccountType type = AccountIdentifierUtils.detectAccountType(rawAccount);
            if (type == AccountIdentifierUtils.AccountType.PHONE) {
                return ResponseEntity.badRequest()
                        .body(Map.of("error", "暂未接入短信验证服务，无法通过手机号找回密码，请使用已验证邮箱找回密码"));
            }
            if (type == AccountIdentifierUtils.AccountType.EMAIL) {
                emailInput = rawAccount;
            }
        }

        String normalizedEmail = EmailVerificationService.normalize(emailInput);
        if (normalizedEmail.isEmpty() || !EmailVerificationService.isValidEmail(normalizedEmail)) {
            return ResponseEntity.badRequest().body(Map.of("error", "请输入有效的绑定邮箱地址"));
        }
        if (emailCode == null || emailCode.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "请输入邮箱验证码"));
        }
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 72) {
            return ResponseEntity.badRequest().body(Map.of("error", "新密码长度须在 6-72 位之间"));
        }
        if (confirmPassword != null && !newPassword.equals(confirmPassword)) {
            return ResponseEntity.badRequest().body(Map.of("error", "两次输入的新密码不一致"));
        }

        EmailVerificationService.VerifyResult verifyResult = emailVerificationService.verifyAndConsume(
                VerificationPurpose.PASSWORD_RESET, normalizedEmail, emailCode, clientIp);
        if (!verifyResult.success()) {
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_VERIFY_FAIL, clientIp, normalizedEmail, null, false,
                    "PASSWORD_RESET code invalid");
            return ResponseEntity.badRequest().body(Map.of("error", verifyResult.message()));
        }

        Optional<SysUser> userOpt = sysUserRepository.findByEmailIgnoreCase(normalizedEmail);
        if (userOpt.isEmpty() || !userOpt.get().isEnabled()
                || userOpt.get().getEmailVerified() == null || userOpt.get().getEmailVerified() != 1) {
            return ResponseEntity.badRequest().body(Map.of("error", "该邮箱未绑定可重置密码的有效账户"));
        }

        SysUser user = userOpt.get();
        user.setPassword(effectivePasswordEncoder().encode(newPassword));
        user.setTokenVersion((user.getTokenVersion() != null ? user.getTokenVersion() : 0) + 1);
        sysUserRepository.save(user);

        loginAttemptService.recordSuccess(clientIp, normalizedEmail);
        loginAttemptService.recordSuccess(clientIp, user.getUsername());
        recordAudit(SecurityAuditService.EVENT_PASSWORD_RESET, clientIp, normalizedEmail, user.getId(), true,
                "Password reset via verified email");

        return ResponseEntity.ok(Map.of("code", 200, "message", "密码重置成功，请使用新密码登录"));
    }

    /**
     * 已登录用户修改密码（校验原密码 + 限流 + 吊销旧令牌并签发新令牌）。
     */
    @PutMapping("/password")
    public ResponseEntity<?> changePassword(@RequestBody(required = false) Map<String, String> body,
                                            HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "未认证"));
        }
        Optional<SysUser> userOpt = sysUserRepository.findByUsernameIgnoreCase(auth.getName());
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "用户不存在"));
        }
        SysUser user = userOpt.get();
        String clientIp = resolveClientIp(request);

        if (rateLimitService != null && rateLimitEnabled()) {
            int limit = securityProperties != null
                    ? securityProperties.getRateLimit().getPasswordChangeUserPerHour()
                    : 10;
            RateLimitService.RateLimitDecision userLimit =
                    rateLimitService.tryAcquire("rl:pwdchg:user:h:" + user.getId(), limit, Duration.ofHours(1));
            if (!userLimit.allowed()) {
                recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, user.getUsername(), user.getId(), false,
                        "Password change user rate limit exceeded");
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, String.valueOf(userLimit.retryAfterSeconds()))
                        .body(Map.of("error", "修改密码过于频繁，请稍后再试", "retryAfter", userLimit.retryAfterSeconds()));
            }
        }

        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "请求参数不能为空"));
        }
        String oldPassword = body.get("oldPassword");
        String newPassword = body.get("newPassword");
        String confirmPassword = body.get("confirmPassword");

        if (oldPassword == null || oldPassword.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "请输入当前密码"));
        }
        if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 72) {
            return ResponseEntity.badRequest().body(Map.of("error", "新密码长度须在 6-72 位之间"));
        }
        if (confirmPassword != null && !newPassword.equals(confirmPassword)) {
            return ResponseEntity.badRequest().body(Map.of("error", "两次输入的新密码不一致"));
        }

        PasswordEncoder encoder = effectivePasswordEncoder();
        if (!encoder.matches(oldPassword, user.getPassword())) {
            recordAudit(SecurityAuditService.EVENT_PASSWORD_CHANGE, clientIp, user.getUsername(), user.getId(), false,
                    "Old password mismatch");
            return ResponseEntity.badRequest().body(Map.of("error", "当前密码不正确"));
        }
        if (encoder.matches(newPassword, user.getPassword())) {
            return ResponseEntity.badRequest().body(Map.of("error", "新密码不能与当前密码相同"));
        }

        user.setPassword(encoder.encode(newPassword));
        user.setTokenVersion((user.getTokenVersion() != null ? user.getTokenVersion() : 0) + 1);
        sysUserRepository.save(user);

        String newAccessToken = jwtTokenProvider.generateAccessToken(user);
        String newRefreshId = UUID.randomUUID().toString();
        String newRefreshToken = jwtTokenProvider.generateRefreshToken(user, newRefreshId);
        if (tokenSessionService != null) {
            tokenSessionService.storeRefreshToken(
                    newRefreshId, user.getId(), newRefreshToken, jwtTokenProvider.getRefreshExpirationMs());
        }

        recordAudit(SecurityAuditService.EVENT_PASSWORD_CHANGE, clientIp, user.getUsername(), user.getId(), true,
                "Password changed");

        Map<String, Object> data = new HashMap<>();
        data.put("token", newAccessToken);
        data.put("refreshToken", newRefreshToken);
        data.put("expiresIn", jwtTokenProvider.getAccessExpirationMs() / 1000);
        return ResponseEntity.ok(Map.of("code", 200, "message", "密码修改成功", "data", data));
    }

    /**
     * 已登录用户绑定或更换已验证邮箱（兼容历史无邮箱账号补充邮箱）。
     */
    @PostMapping("/email/bind")
    public ResponseEntity<?> bindVerifiedEmail(@RequestBody(required = false) Map<String, String> body,
                                               HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "未认证"));
        }
        Optional<SysUser> userOpt = sysUserRepository.findByUsernameIgnoreCase(auth.getName());
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "用户不存在"));
        }
        SysUser user = userOpt.get();
        if (body == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "请求参数不能为空"));
        }

        String currentPassword = body.get("currentPassword");
        String email = EmailVerificationService.normalize(body.get("email"));
        String emailCode = body.get("emailCode");
        String clientIp = resolveClientIp(request);

        if (currentPassword == null || !effectivePasswordEncoder().matches(currentPassword, user.getPassword())) {
            return ResponseEntity.badRequest().body(Map.of("error", "当前密码校验失败"));
        }
        if (email.isEmpty() || !EmailVerificationService.isValidEmail(email)) {
            return ResponseEntity.badRequest().body(Map.of("error", "邮箱格式不正确"));
        }
        boolean conflict = accountLookupService != null
                ? accountLookupService.hasEmailConflict(email, user.getId())
                : (sysUserRepository.existsByEmailIgnoreCase(email) && !email.equalsIgnoreCase(user.getEmail()));
        if (conflict) {
            return ResponseEntity.badRequest().body(Map.of("error", "该邮箱已被其他账号绑定"));
        }

        EmailVerificationService.VerifyResult verifyResult = emailVerificationService.verifyAndConsume(
                VerificationPurpose.EMAIL_BIND, email, emailCode, clientIp);
        if (!verifyResult.success()) {
            recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_VERIFY_FAIL, clientIp, email, user.getId(), false,
                    "EMAIL_BIND code invalid");
            return ResponseEntity.badRequest().body(Map.of("error", verifyResult.message()));
        }

        user.setEmail(email);
        user.setEmailVerified(1);
        if (user.isEnabled()) {
            user.setAccountStatus("ACTIVE");
        }
        sysUserRepository.save(user);

        return ResponseEntity.ok(Map.of(
                "code", 200,
                "message", "邮箱绑定并验证成功",
                "data", Map.of("email", email, "emailVerified", 1, "accountStatus", user.getAccountStatus())
        ));
    }

    @GetMapping("/verify")
    public ResponseEntity<?> verify() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            Map<String, Object> error = new HashMap<>();
            error.put("authenticated", false);
            error.put("error", "未认证");
            return ResponseEntity.status(401).body(error);
        }

        String username = auth.getName();
        var userOpt = sysUserRepository.findByUsernameIgnoreCase(username);

        Map<String, Object> response = new HashMap<>();
        response.put("authenticated", true);
        response.put("username", username);
        response.put("role", auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN")) ? "ROLE_ADMIN" : "ROLE_USER");

        if (userOpt.isPresent()) {
            SysUser u = userOpt.get();
            response.putAll(buildUserPayload(u));
        }

        return ResponseEntity.ok(response);
    }

    // ── Helpers ─────────────────────────────────────────────────

    private AuthAccountLookupService.LookupResult lookupUser(String rawAccount) {
        if (accountLookupService != null) {
            return accountLookupService.findUserByAccount(rawAccount);
        }
        AccountIdentifierUtils.AccountType type = AccountIdentifierUtils.detectAccountType(rawAccount);
        return switch (type) {
            case EMAIL -> {
                String norm = AccountIdentifierUtils.normalizeEmail(rawAccount);
                yield new AuthAccountLookupService.LookupResult(type, norm, sysUserRepository.findByEmailIgnoreCase(norm));
            }
            case PHONE -> {
                String norm = AccountIdentifierUtils.normalizePhone(rawAccount);
                yield new AuthAccountLookupService.LookupResult(type, norm != null ? norm : rawAccount,
                        norm != null ? sysUserRepository.findByPhone(norm) : Optional.empty());
            }
            case USERNAME -> {
                String norm = AccountIdentifierUtils.normalizeUsername(rawAccount);
                yield new AuthAccountLookupService.LookupResult(type, norm, sysUserRepository.findByUsernameIgnoreCase(norm));
            }
        };
    }

    private PasswordEncoder effectivePasswordEncoder() {
        if (passwordEncoder == null) {
            passwordEncoder = new BCryptPasswordEncoder();
        }
        return passwordEncoder;
    }

    private boolean rateLimitEnabled() {
        return securityProperties == null || securityProperties.getRateLimit().isEnabled();
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (clientIpResolver != null) {
            return clientIpResolver.resolve(request);
        }
        return request == null || request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }

    private String resolveDeviceId(Map<String, String> body, HttpServletRequest request) {
        String fromBody = body == null ? null : body.get("deviceId");
        if (fromBody != null && !fromBody.isBlank()) {
            return fromBody.trim().length() <= 64 ? fromBody.trim() : fromBody.trim().substring(0, 64);
        }
        if (request != null) {
            String header = request.getHeader("X-Device-Id");
            if (header != null && !header.isBlank()) {
                return header.trim().length() <= 64 ? header.trim() : header.trim().substring(0, 64);
            }
        }
        return null;
    }

    private ResponseEntity<?> okEmailCodeResponse(String normalizedEmail,
                                                  EmailVerificationService.SendCodeResult result,
                                                  String message) {
        Map<String, Object> data = new HashMap<>();
        data.put("maskedEmail", EmailVerificationService.maskEmail(normalizedEmail));
        data.put("expireSeconds", result.expireSeconds());
        data.put("resendAfter", result.retryAfterSeconds());

        Map<String, Object> response = new HashMap<>();
        response.put("code", 200);
        response.put("message", message);
        response.put("data", data);
        return ResponseEntity.ok(response);
    }

    private ResponseEntity<?> captchaRequiredResponse(String message) {
        Map<String, Object> body = new HashMap<>();
        body.put("error", message);
        body.put("captchaRequired", true);
        body.put("turnstileSiteKey",
                turnstileVerificationService != null ? turnstileVerificationService.getSiteKey() : "");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }

    private void recordAudit(String eventType, String clientIp, String target,
                             Long userId, boolean success, String detail) {
        if (securityAuditService != null) {
            securityAuditService.recordEvent(eventType, clientIp, target, userId, success, detail);
        }
    }

    private Map<String, Object> buildUserPayload(SysUser u) {
        Map<String, Object> data = new HashMap<>();
        data.put("id", u.getId());
        data.put("username", u.getUsername());
        data.put("nickname", u.getNickname() != null ? u.getNickname() : u.getUsername());
        data.put("phone", u.getPhone());
        data.put("phoneVerified", u.getPhoneVerified() != null ? u.getPhoneVerified() : 0);
        data.put("email", u.getEmail());
        data.put("emailVerified", u.getEmailVerified() != null ? u.getEmailVerified() : 0);
        data.put("role", u.getRole());
        data.put("status", u.getStatus());
        data.put("accountStatus", u.getAccountStatus());
        data.put("legacyUserNeedsEmailBinding", u.getEmail() == null || u.getEmail().isBlank());
        data.put("isVerified", u.getIsVerified());
        data.put("realName", u.getRealName());
        data.put("idCard", u.getIdCard());
        data.put("avatarUrl", u.getAvatarUrl());
        data.put("gender", u.getGender());
        data.put("birthday", u.getBirthday() != null ? u.getBirthday().toString() : null);
        data.put("remark", u.getRemark());
        data.put("lastUsernameChangeTime",
                u.getLastUsernameChangeTime() != null ? u.getLastUsernameChangeTime().toString() : null);
        data.put("createTime", u.getCreateTime() != null ? u.getCreateTime().toString() : null);
        return data;
    }
}
