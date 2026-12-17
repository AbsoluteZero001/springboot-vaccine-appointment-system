package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.entity.SysUser;
import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * 当前登录主体识别与资源归属权限校验辅助类（防止越权 IDOR）。
 */
@Component
public class AuthSecurityHelper {

    @Autowired
    private SysUserRepository sysUserRepository;

    public SysUser requireAuthenticatedUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new AccessDeniedException("未登录或凭证已失效");
        }
        return sysUserRepository.findByUsernameIgnoreCase(authentication.getName())
                .orElseThrow(() -> new AccessDeniedException("当前用户不存在或已失效"));
    }

    public boolean isAdmin(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    public SysUser requireOwnerOrAdmin(Authentication authentication, Long targetUserId) {
        SysUser current = requireAuthenticatedUser(authentication);
        if (!isAdmin(authentication) && (targetUserId == null || !current.getId().equals(targetUserId))) {
            throw new AccessDeniedException("无权访问或修改其他用户的资源");
        }
        return current;
    }

    public SysUser requireSelfOwner(Authentication authentication, Long targetUserId) {
        SysUser current = requireAuthenticatedUser(authentication);
        if (targetUserId == null || !current.getId().equals(targetUserId)) {
            throw new AccessDeniedException("仅允许操作当前登录账号本人的安全设置");
        }
        return current;
    }
}
