package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils;
import com.springboot.vaccineappointmentsystem.util.AccountIdentifierUtils.AccountType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * 统一账号识别与跨字段查重服务。
 *
 * <p>根据输入自动识别用户名 / 邮箱 / 手机号并查询唯一用户，
 * 同时在注册与资料变更时拦截用户名、邮箱、手机号之间的跨字段碰撞。</p>
 */
@Service
public class AuthAccountLookupService {

    @Autowired
    private SysUserRepository sysUserRepository;

    public record LookupResult(AccountType detectedType, String normalizedAccount, Optional<SysUser> user) {
    }

    public LookupResult findUserByAccount(String rawAccount) {
        if (rawAccount == null || rawAccount.isBlank()) {
            return new LookupResult(AccountType.USERNAME, "", Optional.empty());
        }
        AccountType type = AccountIdentifierUtils.detectAccountType(rawAccount);
        return switch (type) {
            case EMAIL -> {
                String email = AccountIdentifierUtils.normalizeEmail(rawAccount);
                Optional<SysUser> found = sysUserRepository.findByEmailIgnoreCase(email);
                if (found.isEmpty()) {
                    // 兼容极端历史用户名含 @ 的情况（新注册已禁止）
                    found = sysUserRepository.findByUsernameIgnoreCase(rawAccount.trim());
                }
                yield new LookupResult(AccountType.EMAIL, email, found);
            }
            case PHONE -> {
                String phone = AccountIdentifierUtils.normalizePhone(rawAccount);
                Optional<SysUser> found = phone == null
                        ? Optional.empty()
                        : sysUserRepository.findByPhone(phone);
                if (found.isEmpty()) {
                    // 兼容极端历史 11 位数字用户名（新注册已禁止）
                    found = sysUserRepository.findByUsernameIgnoreCase(rawAccount.trim());
                }
                yield new LookupResult(AccountType.PHONE, phone != null ? phone : rawAccount.trim(), found);
            }
            case USERNAME -> {
                String username = AccountIdentifierUtils.normalizeUsername(rawAccount);
                Optional<SysUser> found = sysUserRepository.findByUsernameIgnoreCase(username);
                yield new LookupResult(AccountType.USERNAME, username, found);
            }
        };
    }

    public boolean hasUsernameConflict(String username, Long excludeUserId) {
        Optional<SysUser> byUsername = sysUserRepository.findByUsernameIgnoreCase(username);
        if (byUsername.isPresent() && !byUsername.get().getId().equals(excludeUserId)) {
            return true;
        }
        Optional<SysUser> byEmail = sysUserRepository.findByEmailIgnoreCase(username);
        if (byEmail.isPresent() && !byEmail.get().getId().equals(excludeUserId)) {
            return true;
        }
        Optional<SysUser> byPhone = sysUserRepository.findByPhone(username);
        return byPhone.isPresent() && !byPhone.get().getId().equals(excludeUserId);
    }

    public boolean hasEmailConflict(String normalizedEmail, Long excludeUserId) {
        Optional<SysUser> byEmail = sysUserRepository.findByEmailIgnoreCase(normalizedEmail);
        if (byEmail.isPresent() && !byEmail.get().getId().equals(excludeUserId)) {
            return true;
        }
        Optional<SysUser> byUsername = sysUserRepository.findByUsernameIgnoreCase(normalizedEmail);
        return byUsername.isPresent() && !byUsername.get().getId().equals(excludeUserId);
    }

    public boolean hasPhoneConflict(String normalizedPhone, Long excludeUserId) {
        if (normalizedPhone == null) {
            return false;
        }
        Optional<SysUser> byPhone = sysUserRepository.findByPhone(normalizedPhone);
        if (byPhone.isPresent() && !byPhone.get().getId().equals(excludeUserId)) {
            return true;
        }
        Optional<SysUser> byUsername = sysUserRepository.findByUsernameIgnoreCase(normalizedPhone);
        return byUsername.isPresent() && !byUsername.get().getId().equals(excludeUserId);
    }
}
