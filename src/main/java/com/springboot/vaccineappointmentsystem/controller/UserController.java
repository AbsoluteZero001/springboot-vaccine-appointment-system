package com.springboot.vaccineappointmentsystem.controller;

import com.springboot.vaccineappointmentsystem.config.JwtTokenProvider;
import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.service.AuthAccountLookupService;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService;
import com.springboot.vaccineappointmentsystem.service.EmailVerificationService.VerificationPurpose;
import com.springboot.vaccineappointmentsystem.service.FileStorageService;
import com.springboot.vaccineappointmentsystem.service.TokenSessionService;
import com.springboot.vaccineappointmentsystem.service.security.AuthSecurityHelper;
import com.springboot.vaccineappointmentsystem.service.security.ClientIpResolver;
import com.springboot.vaccineappointmentsystem.service.security.LocalCaptchaService;
import com.springboot.vaccineappointmentsystem.service.security.MailSecurityUnavailableException;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitResponseHelper;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.BatchRateLimitDecision;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaMode;
import com.springboot.vaccineappointmentsystem.service.security.RateLimitService.QuotaSpec;
import com.springboot.vaccineappointmentsystem.service.security.RiskControlService;
import com.springboot.vaccineappointmentsystem.service.security.RiskControlService.RiskAssessment;
import com.springboot.vaccineappointmentsystem.service.security.SecurityAuditService;
import com.springboot.vaccineappointmentsystem.service.security.TurnstileVerificationService;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/users")
public class UserController {

    @Autowired
    private SysUserRepository sysUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private FileStorageService fileStorageService;

    @Autowired
    private EmailVerificationService emailVerificationService;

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
    private SecurityProperties securityProperties;

    @Autowired(required = false)
    private AuthSecurityHelper authSecurityHelper;

    @Autowired(required = false)
    private JwtTokenProvider jwtTokenProvider;

    @Autowired(required = false)
    private TokenSessionService tokenSessionService;

    @Autowired(required = false)
    private LocalCaptchaService localCaptchaService;

    @Autowired(required = false)
    private RiskControlService riskControlService;

    private static final Pattern ID_CARD_PATTERN = Pattern.compile("^[1-9]\\d{5}(18|19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])\\d{3}[\\dXx]$");
    private static final long ONE_YEAR_SECONDS = 365L * 24 * 60 * 60;

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String clientIp = resolveClientIp(request);
        String deviceId = resolveDeviceId(body, request);
        try {
            // 1. 基础格式校验（纯语法校验，不查数据库，防止未授权参数枚举）
            String username = AccountIdentifierUtils.normalizeUsername(
                    body.get("username") == null ? null : body.get("username").toString());
            String password = body.get("password") == null ? "" : body.get("password").toString();
            String confirmPassword = body.containsKey("confirmPassword") && body.get("confirmPassword") != null
                    ? body.get("confirmPassword").toString()
                    : null;
            String rawPhone = body.get("phone") == null ? null : body.get("phone").toString();
            String phone = AccountIdentifierUtils.normalizePhone(rawPhone);
            String email = AccountIdentifierUtils.normalizeEmail(
                    body.get("email") == null ? null : body.get("email").toString());
            String emailCode = trimToEmpty(body.get("emailCode"));
            String turnstileToken = body.get("turnstileToken") == null ? null : body.get("turnstileToken").toString();
            String captchaId = body.get("captchaId") == null ? null : body.get("captchaId").toString();
            String captchaCode = body.get("captchaCode") == null ? null : body.get("captchaCode").toString();

            if (username.isEmpty()) {
                return badRequest("用户名不能为空");
            }
            if (!AccountIdentifierUtils.isValidUsername(username)) {
                return badRequest("用户名需为 2-50 位字母、数字、下划线、点、短横线或中文，且不可为邮箱或手机号格式");
            }
            if (password.isBlank()) {
                return badRequest("密码不能为空");
            }
            if (password.length() < 6 || password.length() > 72) {
                return badRequest("密码长度须在 6-72 位之间");
            }
            if (confirmPassword != null && !password.equals(confirmPassword)) {
                return badRequest("两次输入的密码不一致");
            }
            if (phone != null && !AccountIdentifierUtils.isValidPhone(phone)) {
                return badRequest("手机号格式不正确，请填写 11 位有效手机号或留空");
            }
            if (email.isEmpty()) {
                return badRequest("邮箱不能为空");
            }
            if (!AccountIdentifierUtils.isValidEmail(email)) {
                return badRequest("邮箱格式不正确，请填写真实可收信的邮箱");
            }
            if (emailCode.isEmpty()) {
                return badRequest("请输入邮箱验证码");
            }

            // 2. IP 滑动窗口限流（单 IP 5 次/10 分钟、10 次/1 小时，不可通过伪造/省略 deviceId 绕过）
            if (rateLimitService != null && rateLimitEnabled()) {
                int ip10m = securityProperties != null ? securityProperties.getRateLimit().getRegisterIpPer10Minutes() : 5;
                int ipHour = securityProperties != null ? securityProperties.getRateLimit().getRegisterIpPerHour() : 10;
                BatchRateLimitDecision ipDecision = rateLimitService.tryAcquireAll(
                        List.of(
                                new QuotaSpec("rl:reg:sw:ip:10m:" + clientIp, ip10m, Duration.ofMinutes(10),
                                        "reg_ip_10m", QuotaMode.SLIDING_ZSET),
                                new QuotaSpec("rl:reg:sw:ip:h:" + clientIp, ipHour, Duration.ofHours(1),
                                        "reg_ip_hour", QuotaMode.SLIDING_ZSET)
                        ),
                        false);
                if (!ipDecision.allowed()) {
                    recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, "register", null, false,
                            "REGISTER_IP_LIMIT");
                    return RateLimitResponseHelper.tooManyRequests(
                            "注册请求过于频繁，请稍后再试", ipDecision.retryAfterSeconds());
                }
                if (deviceId != null) {
                    int devMax = securityProperties != null
                            ? securityProperties.getRateLimit().getRegisterDevicePerHour() : 5;
                    BatchRateLimitDecision devDecision = rateLimitService.tryAcquireAll(
                            List.of(new QuotaSpec("rl:reg:sw:dev:h:" + deviceId, devMax, Duration.ofHours(1),
                                    "reg_dev_hour", QuotaMode.SLIDING_ZSET)),
                            false);
                    if (!devDecision.allowed()) {
                        recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, "register", null, false,
                                "REGISTER_DEVICE_LIMIT");
                        return RateLimitResponseHelper.tooManyRequests(
                                "当前设备注册过于频繁，请稍后再试", devDecision.retryAfterSeconds());
                    }
                }
            }

            // 3. 临时邮箱拦截（仅作用于注册等高风险入口）
            if (riskControlService != null && riskControlService.shouldBlockDisposableEmail()
                    && riskControlService.isDisposableEmail(email)) {
                riskControlService.recordRegisterFailure(clientIp, email, deviceId);
                recordAudit(SecurityAuditService.EVENT_REGISTER_FAIL, clientIp, email, null, false,
                        "TEMP_EMAIL_BLOCKED");
                return ResponseEntity.badRequest().body(Map.of(
                        "success", false,
                        "code", 400,
                        "errorCode", "TEMP_EMAIL_BLOCKED",
                        "error", "暂不支持使用临时或一次性邮箱注册，请使用常用邮箱",
                        "message", "暂不支持使用临时或一次性邮箱注册，请使用常用邮箱"
                ));
            }

            // 4. 风险评分 + 双通道人机验证（支持 Turnstile 与国内本地图形验证码；共享 NAT 通过验证后自动恢复）
            RiskAssessment risk = riskControlService != null
                    ? riskControlService.evaluate(clientIp, email, deviceId,
                    request == null ? null : request.getHeader("User-Agent"))
                    : RiskAssessment.allowLow();
            boolean policyRequired = turnstileVerificationService != null
                    && turnstileVerificationService.isRequiredForRegister(clientIp);
            if (policyRequired || risk.challengeRequired() || risk.temporarilyBlocked()) {
                ResponseEntity<?> challengeFail = verifyRegisterChallenge(
                        turnstileToken, captchaId, captchaCode, clientIp, email, risk);
                if (challengeFail != null) {
                    return challengeFail;
                }
                if (riskControlService != null) {
                    riskControlService.grantNatHumanPass(clientIp);
                }
            }

            // 5. 先预校验邮箱验证码有效性（不提前消费，避免用户名冲突误废合法用户验证码），防止未验码批量探测账号是否存在
            EmailVerificationService.VerifyResult preCheck =
                    emailVerificationService.verifyWithoutConsume(VerificationPurpose.REGISTER, email, emailCode, clientIp);
            if (!preCheck.success()) {
                if (riskControlService != null) {
                    riskControlService.recordRegisterFailure(clientIp, email, deviceId);
                }
                recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_VERIFY_FAIL, clientIp, email, null, false,
                        "REGISTER code invalid");
                return badRequest(preCheck.message());
            }

            // 6. 跨字段唯一性校验（仅在验证码已验证通过后执行，防止未验码枚举用户名/手机号/邮箱）
            if (hasUsernameConflict(username, -1L)) {
                if (riskControlService != null) {
                    riskControlService.recordRegisterFailure(clientIp, email, deviceId);
                }
                return badRequest("用户名已存在或与其他账号标识冲突，请更换用户名");
            }
            if (phone != null && hasPhoneConflict(phone, -1L)) {
                if (riskControlService != null) {
                    riskControlService.recordRegisterFailure(clientIp, email, deviceId);
                }
                return badRequest("手机号已被使用，请更换或直接登录");
            }
            if (hasEmailConflict(email, -1L)) {
                if (riskControlService != null) {
                    riskControlService.recordRegisterFailure(clientIp, email, deviceId);
                }
                return badRequest("该邮箱不可用于注册，请直接登录或找回密码");
            }

            // 7. 原子消费验证码（防并发同一验证码多开注册）并创建账户
            EmailVerificationService.VerifyResult consumeResult =
                    emailVerificationService.verifyAndConsume(VerificationPurpose.REGISTER, email, emailCode, clientIp);
            if (!consumeResult.success()) {
                recordAudit(SecurityAuditService.EVENT_EMAIL_CODE_VERIFY_FAIL, clientIp, email, null, false,
                        "REGISTER code consume race failed");
                return badRequest(consumeResult.message());
            }

            // 服务端强制初始安全状态，绝不采信前端传入的 role / status / emailVerified / phoneVerified
            SysUser user = new SysUser();
            user.setUsername(username);
            user.setPassword(passwordEncoder.encode(password));
            user.setPhone(phone);
            user.setPhoneVerified(0);
            user.setEmail(email);
            user.setEmailVerified(1);
            user.setRole("ROLE_USER");
            user.setStatus(1);
            user.setAccountStatus("ACTIVE");
            user.setTokenVersion(0);
            user.setNickname(username);

            SysUser saved;
            try {
                saved = sysUserRepository.save(user);
            } catch (DataIntegrityViolationException ex) {
                if (riskControlService != null) {
                    riskControlService.recordRegisterFailure(clientIp, email, deviceId);
                }
                recordAudit(SecurityAuditService.EVENT_REGISTER_FAIL, clientIp, "register", null, false,
                        "DataIntegrityViolation");
                return ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("error", "注册信息不可用，请更换用户名或确认账号状态"));
            }

            if (riskControlService != null) {
                riskControlService.recordRegisterSuccess(clientIp);
            }
            recordAudit(SecurityAuditService.EVENT_REGISTER_SUCCESS, clientIp, username, saved.getId(), true,
                    "Registered with verified email");

            Map<String, Object> response = new HashMap<>();
            response.put("id", saved.getId());
            response.put("username", saved.getUsername());
            response.put("nickname", saved.getNickname());
            response.put("phone", saved.getPhone());
            response.put("phoneVerified", saved.getPhoneVerified());
            response.put("email", saved.getEmail());
            response.put("emailVerified", saved.getEmailVerified());
            response.put("accountStatus", saved.getAccountStatus());
            response.put("message", "注册成功");
            return ResponseEntity.ok(response);
        } catch (MailSecurityUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", e.getMessage(), "errorCode", "SERVICE_UNAVAILABLE"));
        } catch (RuntimeException e) {
            recordAudit(SecurityAuditService.EVENT_REGISTER_FAIL, clientIp, "register", null, false, "Register error");
            return badRequest("注册失败，请检查输入信息后重试");
        }
    }

    private String trimToEmpty(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public List<SysUser> getAllUsers() {
        return sysUserRepository.findByRole("ROLE_USER");
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getUserById(@PathVariable Long id) {
        requireOwnerOrAdmin(id);
        return sysUserRepository.findById(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping("/username/{username}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> getUserByUsername(@PathVariable String username) {
        return sysUserRepository.findByUsernameIgnoreCase(username)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> updateUser(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        var opt = sysUserRepository.findById(id);
        if (opt.isEmpty()) {
            return badRequest("用户未找到");
        }
        SysUser user = opt.get();
        if (body.get("status") != null) {
            int newStatus = ((Number) body.get("status")).intValue();
            user.setStatus(newStatus);
            if (newStatus == 0) {
                user.setAccountStatus("DISABLED");
                user.setTokenVersion((user.getTokenVersion() != null ? user.getTokenVersion() : 0) + 1);
            } else if (user.isEmailPendingVerification()) {
                user.setAccountStatus("PENDING_VERIFICATION");
            } else {
                user.setAccountStatus("ACTIVE");
            }
        }
        if (body.containsKey("phone")) {
            String phone = AccountIdentifierUtils.normalizePhone(
                    body.get("phone") == null ? null : body.get("phone").toString());
            if (phone != null && !AccountIdentifierUtils.isValidPhone(phone)) {
                return badRequest("手机号格式不正确");
            }
            if (phone != null && hasPhoneConflict(phone, user.getId())) {
                return badRequest("手机号已注册");
            }
            if (!java.util.Objects.equals(phone, user.getPhone())) {
                user.setPhone(phone);
                user.setPhoneVerified(0);
            }
        }
        if (body.get("remark") != null) {
            user.setRemark(body.get("remark").toString());
        }
        sysUserRepository.save(user);
        return ResponseEntity.ok(user);
    }

    // ── Profile management ──────────────────────────────────────

    @PutMapping("/{id}/profile")
    public ResponseEntity<?> updateProfile(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        requireOwnerOrAdmin(id);
        var opt = sysUserRepository.findById(id);
        if (opt.isEmpty()) return badRequest("用户未找到");
        SysUser user = opt.get();

        if (body.get("nickname") != null) {
            String nickname = body.get("nickname").toString().trim();
            if (nickname.isBlank()) return badRequest("昵称不能为空");
            if (nickname.length() > 50) return badRequest("昵称最长50个字符");
            user.setNickname(nickname);
        }
        if (body.get("gender") != null) {
            user.setGender(((Number) body.get("gender")).intValue());
        }
        if (body.get("birthday") != null) {
            String bday = body.get("birthday").toString().trim();
            if (!bday.isEmpty()) {
                user.setBirthday(java.time.LocalDate.parse(bday));
            }
        }
        if (body.containsKey("phone")) {
            String incomingPhone = AccountIdentifierUtils.normalizePhone(
                    body.get("phone") == null ? null : body.get("phone").toString());
            String existingPhone = AccountIdentifierUtils.normalizePhone(user.getPhone());
            // 若用户已有绑定手机号且试图变更，禁止通过普通资料接口静默覆盖，必须走安全验证接口
            if (existingPhone != null && !existingPhone.equals(incomingPhone)) {
                return badRequest("变更已绑定手机号需要完成安全身份验证，请使用「变更手机号」入口");
            }
            if (existingPhone == null && incomingPhone != null) {
                if (!AccountIdentifierUtils.isValidPhone(incomingPhone)) {
                    return badRequest("手机号格式不正确");
                }
                if (hasPhoneConflict(incomingPhone, user.getId())) {
                    return badRequest("手机号已注册");
                }
                user.setPhone(incomingPhone);
                user.setPhoneVerified(0);
            }
        }
        if (body.get("remark") != null) {
            String remark = body.get("remark").toString();
            if (remark.length() > 500) return badRequest("备注最长500个字符");
            user.setRemark(remark);
        }
        sysUserRepository.save(user);
        return ResponseEntity.ok(user);
    }

    /**
     * 安全变更绑定手机号：校验当前密码（如已绑定邮箱则同时校验邮箱安全验证码），且未接入短信服务时绝不伪造 phoneVerified=1。
     */
    @PutMapping("/{id}/phone")
    public ResponseEntity<?> updatePhone(@PathVariable Long id,
                                         @RequestBody(required = false) Map<String, String> body,
                                         HttpServletRequest request) {
        // 严格校验当前 JWT 身份与目标用户 ID 一致（本人操作本人安全设置）
        if (authSecurityHelper != null) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            authSecurityHelper.requireSelfOwner(auth, id);
        }
        String clientIp = resolveClientIp(request);

        // 先完成身份校验，再按单用户 5 次/10 分钟 + 单 IP 10 次/10 分钟滑动窗口限流
        if (rateLimitService != null && rateLimitEnabled()) {
            int user10m = securityProperties != null
                    ? securityProperties.getRateLimit().getPhoneChangeUserPer10Minutes() : 5;
            int ip10m = securityProperties != null
                    ? securityProperties.getRateLimit().getPhoneChangeIpPer10Minutes() : 10;
            BatchRateLimitDecision decision = rateLimitService.tryAcquireAll(
                    List.of(
                            new QuotaSpec("rl:phoneupd:sw:user:10m:" + id, user10m, Duration.ofMinutes(10),
                                    "phone_user_10m", QuotaMode.SLIDING_ZSET),
                            new QuotaSpec("rl:phoneupd:sw:ip:10m:" + clientIp, ip10m, Duration.ofMinutes(10),
                                    "phone_ip_10m", QuotaMode.SLIDING_ZSET)
                    ),
                    false);
            if (!decision.allowed()) {
                String reason = "phone_ip_10m".equals(decision.rejectedLabel())
                        ? "PHONE_CHANGE_IP_LIMIT"
                        : "PHONE_CHANGE_USER_LIMIT";
                recordAudit(SecurityAuditService.EVENT_RATE_LIMITED, clientIp, "user:" + id, id, false, reason);
                return RateLimitResponseHelper.tooManyRequests(
                        "手机号修改请求过于频繁，请稍后再试", decision.retryAfterSeconds());
            }
        }

        var opt = sysUserRepository.findById(id);
        if (opt.isEmpty()) return badRequest("用户未找到");
        SysUser user = opt.get();
        if (body == null) return badRequest("请求参数不能为空");

        String turnstileToken = body.get("turnstileToken");
        String captchaId = body.get("captchaId");
        String captchaCode = body.get("captchaCode");
        if (turnstileVerificationService != null && turnstileVerificationService.isRequiredForSensitiveAccountOp(clientIp)) {
            TurnstileVerificationService.DualChannelOutcome outcome =
                    turnstileVerificationService.verifyChallenge(
                            true, turnstileToken, captchaId, captchaCode, clientIp, localCaptchaService);
            if (!outcome.success()) {
                recordAudit(SecurityAuditService.EVENT_TURNSTILE_FAIL, clientIp, user.getUsername(), id, false,
                        "RISK_CHALLENGE_REQUIRED:" + outcome.channel());
                return RateLimitResponseHelper.challengeRequired(
                        "RISK_CHALLENGE_REQUIRED",
                        outcome.message(),
                        outcome.channel(),
                        outcome.localCaptchaAvailable(),
                        turnstileVerificationService.getSiteKey(),
                        0
                );
            }
        }

        if (user.getPhoneVerified() != null && user.getPhoneVerified() == 1) {
            return badRequest("已通过短信认证的手机号变更需完成原手机号短信验证，当前系统暂未接入短信服务");
        }

        String currentPassword = body.get("currentPassword");
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPassword())) {
            return badRequest("当前密码校验失败");
        }

        boolean alreadyHasPhone = user.getPhone() != null && !user.getPhone().isBlank();
        boolean hasVerifiedEmail = user.getEmail() != null && !user.getEmail().isBlank()
                && user.getEmailVerified() != null && user.getEmailVerified() == 1;
        if (alreadyHasPhone && hasVerifiedEmail) {
            String emailCode = body.get("emailCode");
            if (emailCode == null || emailCode.isBlank()) {
                return badRequest("更换已绑定手机号需输入邮箱安全验证码");
            }
            EmailVerificationService.VerifyResult verify = emailVerificationService.verifyAndConsume(
                    VerificationPurpose.PHONE_CHANGE, user.getEmail(), emailCode, clientIp);
            if (!verify.success()) {
                return badRequest(verify.message());
            }
        }

        String newPhone = AccountIdentifierUtils.normalizePhone(body.get("phone"));
        if (newPhone == null || !AccountIdentifierUtils.isValidPhone(newPhone)) {
            return badRequest("手机号格式不正确，请输入 11 位有效手机号");
        }
        if (hasPhoneConflict(newPhone, user.getId())) {
            return badRequest("手机号已被其他账户绑定");
        }

        user.setPhone(newPhone);
        user.setPhoneVerified(0); // 未接入短信验证服务，明确标记为已绑定未验证
        sysUserRepository.save(user);

        return ResponseEntity.ok(Map.of(
                "phone", newPhone,
                "phoneVerified", 0,
                "message", "手机号已绑定（当前未接入短信验证，状态为：已绑定未验证）"
        ));
    }

    // ── Username modification (once per year) ────────────────────

    @PutMapping("/{id}/username")
    public ResponseEntity<?> updateUsername(@PathVariable Long id, @RequestBody Map<String, String> body) {
        requireOwnerOrAdmin(id);
        var opt = sysUserRepository.findById(id);
        if (opt.isEmpty()) return badRequest("用户未找到");
        SysUser user = opt.get();

        String newUsername = AccountIdentifierUtils.normalizeUsername(body.get("username"));
        if (newUsername.isBlank()) {
            return badRequest("用户名不能为空");
        }
        if (newUsername.length() < 3 || newUsername.length() > 50) {
            return badRequest("用户名长度须在3-50个字符之间");
        }
        if (!AccountIdentifierUtils.isValidUsername(newUsername)) {
            return badRequest("用户名仅支持字母、数字、下划线、点、短横线或中文，且不可为邮箱或手机号格式");
        }
        if (hasUsernameConflict(newUsername, user.getId())) {
            return badRequest("用户名已被占用或与其他账号标识冲突");
        }

        // Check 1-year cooldown
        if (user.getLastUsernameChangeTime() != null) {
            long secondsSinceLastChange = java.time.Duration.between(
                    user.getLastUsernameChangeTime(), java.time.LocalDateTime.now()).getSeconds();
            if (secondsSinceLastChange < ONE_YEAR_SECONDS) {
                long remainingDays = (ONE_YEAR_SECONDS - secondsSinceLastChange) / (24 * 60 * 60);
                return badRequest("用户名修改间隔不足一年，还需等待 " + remainingDays + " 天");
            }
        }

        user.setUsername(newUsername);
        user.setLastUsernameChangeTime(java.time.LocalDateTime.now());
        sysUserRepository.save(user);

        Map<String, Object> resp = new HashMap<>();
        resp.put("username", newUsername);
        resp.put("lastUsernameChangeTime", user.getLastUsernameChangeTime().toString());
        resp.put("message", "用户名修改成功（每年仅可修改一次）");
        if (jwtTokenProvider != null) {
            String freshToken = jwtTokenProvider.generateAccessToken(user);
            String refreshId = UUID.randomUUID().toString();
            String freshRefresh = jwtTokenProvider.generateRefreshToken(user, refreshId);
            if (tokenSessionService != null) {
                tokenSessionService.storeRefreshToken(
                        refreshId, user.getId(), freshRefresh, jwtTokenProvider.getRefreshExpirationMs());
            }
            resp.put("token", freshToken);
            resp.put("refreshToken", freshRefresh);
        }
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/{id}/avatar")
    public ResponseEntity<?> uploadAvatar(@PathVariable Long id, @RequestParam("file") MultipartFile file) {
        requireOwnerOrAdmin(id);
        try {
            if (file.isEmpty()) return badRequest("文件为空");
            String contentType = file.getContentType();
            if (contentType == null || !contentType.startsWith("image/")) {
                return badRequest("只允许上传图片文件");
            }
            var opt = sysUserRepository.findById(id);
            if (opt.isEmpty()) return badRequest("用户未找到");
            SysUser user = opt.get();
            String avatarUrl = fileStorageService.storeFile(file);
            user.setAvatarUrl(avatarUrl);
            sysUserRepository.save(user);
            Map<String, Object> resp = new HashMap<>();
            resp.put("avatarUrl", avatarUrl);
            resp.put("message", "头像上传成功");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            return badRequest("头像上传失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/verify")
    public ResponseEntity<?> submitRealNameVerify(@PathVariable Long id, @RequestBody Map<String, String> body) {
        requireOwnerOrAdmin(id);
        var opt = sysUserRepository.findById(id);
        if (opt.isEmpty()) return badRequest("用户未找到");
        SysUser user = opt.get();

        String realName = body.get("realName");
        String idCard = body.get("idCard");

        if (realName == null || realName.trim().isBlank()) {
            return badRequest("真实姓名不能为空");
        }
        if (idCard == null || idCard.trim().isBlank()) {
            return badRequest("身份证号不能为空");
        }
        realName = realName.trim();
        idCard = idCard.trim().toUpperCase();

        if (realName.length() < 2 || realName.length() > 50) {
            return badRequest("姓名长度不正确");
        }
        if (!ID_CARD_PATTERN.matcher(idCard).matches()) {
            return badRequest("身份证号格式不正确，请输入18位有效身份证号码");
        }

        char genderDigitChar = idCard.charAt(16);
        if (Character.isDigit(genderDigitChar)) {
            int genderDigit = genderDigitChar - '0';
            int derivedGender = (genderDigit % 2 == 1) ? 1 : 2;
            user.setGender(derivedGender);
        }

        if (user.getBirthday() == null) {
            try {
                String birthDigits = idCard.substring(6, 14);
                user.setBirthday(java.time.LocalDate.parse(birthDigits,
                        java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd")));
            } catch (RuntimeException ignored) {
            }
        }

        user.setRealName(realName);
        user.setIdCard(idCard);
        user.setIsVerified(1);
        sysUserRepository.save(user);

        Map<String, Object> resp = new HashMap<>();
        resp.put("message", "实名认证成功");
        resp.put("isVerified", 1);
        resp.put("gender", user.getGender());
        resp.put("birthday", user.getBirthday() != null ? user.getBirthday().toString() : null);
        return ResponseEntity.ok(resp);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<?> deleteUser(@PathVariable Long id) {
        if (!sysUserRepository.existsById(id)) {
            return badRequest("用户未找到");
        }
        sysUserRepository.deleteById(id);
        Map<String, String> response = new HashMap<>();
        response.put("message", "用户删除成功");
        return ResponseEntity.ok(response);
    }

    // ── Helpers ─────────────────────────────────────────────────

    private ResponseEntity<?> verifyRegisterChallenge(String turnstileToken,
                                                      String captchaId,
                                                      String captchaCode,
                                                      String clientIp,
                                                      String email,
                                                      RiskAssessment risk) {
        if (turnstileVerificationService != null) {
            TurnstileVerificationService.DualChannelOutcome outcome =
                    turnstileVerificationService.verifyChallenge(
                            true, turnstileToken, captchaId, captchaCode, clientIp, localCaptchaService);
            if (!outcome.success()) {
                recordAudit(SecurityAuditService.EVENT_TURNSTILE_FAIL, clientIp, email, null, false,
                        risk.temporarilyBlocked() ? "RISK_TEMP_BLOCKED" : "RISK_CHALLENGE_REQUIRED");
                if (risk.temporarilyBlocked()) {
                    return highRiskRegisterBlockedResponse(risk, outcome.channel(), outcome.localCaptchaAvailable());
                }
                return RateLimitResponseHelper.challengeRequired(
                        risk.challengeRequired() ? "RISK_CHALLENGE_REQUIRED" : "CAPTCHA_REQUIRED",
                        outcome.message(),
                        outcome.channel(),
                        outcome.localCaptchaAvailable(),
                        turnstileVerificationService.getSiteKey(),
                        risk.score()
                );
            }
            return null;
        }
        if (localCaptchaService != null && localCaptchaService.isEnabled()) {
            if (!localCaptchaService.verifyAndConsume(captchaId, captchaCode)) {
                recordAudit(SecurityAuditService.EVENT_TURNSTILE_FAIL, clientIp, email, null, false,
                        "RISK_CHALLENGE_REQUIRED:local");
                if (risk.temporarilyBlocked()) {
                    return highRiskRegisterBlockedResponse(risk, "local", true);
                }
                return RateLimitResponseHelper.challengeRequired(
                        "RISK_CHALLENGE_REQUIRED", "请完成图形验证码验证", "local", true, "", risk.score());
            }
        }
        return null;
    }

    private ResponseEntity<?> highRiskRegisterBlockedResponse(RiskAssessment risk,
                                                             String channel,
                                                             boolean localCaptchaAvailable) {
        long retryAfter = risk.blockRetryAfterSeconds() > 0 ? risk.blockRetryAfterSeconds() : 120L;
        Map<String, Object> resp = new HashMap<>(RateLimitResponseHelper.buildRateLimitedBody(
                "当前网络注册风险较高，请完成人机验证或稍后再试", retryAfter));
        resp.put("captchaRequired", true);
        resp.put("captchaChannel", channel == null ? "local" : channel);
        resp.put("localCaptchaAvailable", localCaptchaAvailable);
        resp.put("turnstileSiteKey", turnstileVerificationService != null ? turnstileVerificationService.getSiteKey() : "");
        resp.put("riskScore", risk.score());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter))
                .body(resp);
    }

    private void requireOwnerOrAdmin(Long targetUserId) {
        if (authSecurityHelper == null) {
            return;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        authSecurityHelper.requireOwnerOrAdmin(auth, targetUserId);
    }

    private boolean hasUsernameConflict(String username, Long excludeUserId) {
        if (accountLookupService != null) {
            return accountLookupService.hasUsernameConflict(username, excludeUserId);
        }
        return sysUserRepository.existsByUsernameIgnoreCase(username)
                || sysUserRepository.existsByEmailIgnoreCase(username)
                || sysUserRepository.existsByPhone(username);
    }

    private boolean hasEmailConflict(String normalizedEmail, Long excludeUserId) {
        if (accountLookupService != null) {
            return accountLookupService.hasEmailConflict(normalizedEmail, excludeUserId);
        }
        return sysUserRepository.existsByEmailIgnoreCase(normalizedEmail)
                || sysUserRepository.existsByUsernameIgnoreCase(normalizedEmail);
    }

    private boolean hasPhoneConflict(String normalizedPhone, Long excludeUserId) {
        if (normalizedPhone == null) {
            return false;
        }
        if (accountLookupService != null) {
            return accountLookupService.hasPhoneConflict(normalizedPhone, excludeUserId);
        }
        return sysUserRepository.existsByPhone(normalizedPhone)
                || sysUserRepository.existsByUsernameIgnoreCase(normalizedPhone);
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

    private String resolveDeviceId(Map<String, Object> body, HttpServletRequest request) {
        Object fromBody = body == null ? null : body.get("deviceId");
        if (fromBody != null && !fromBody.toString().isBlank()) {
            String d = fromBody.toString().trim();
            return d.length() <= 64 ? d : d.substring(0, 64);
        }
        if (request != null) {
            String header = request.getHeader("X-Device-Id");
            if (header != null && !header.isBlank()) {
                String d = header.trim();
                return d.length() <= 64 ? d : d.substring(0, 64);
            }
        }
        return null;
    }

    private void recordAudit(String eventType, String clientIp, String target,
                             Long userId, boolean success, String detail) {
        if (securityAuditService != null) {
            securityAuditService.recordEvent(eventType, clientIp, target, userId, success, detail);
        }
    }

    private ResponseEntity<?> badRequest(String message) {
        Map<String, String> error = new HashMap<>();
        error.put("error", message);
        return ResponseEntity.badRequest().body(error);
    }
}
