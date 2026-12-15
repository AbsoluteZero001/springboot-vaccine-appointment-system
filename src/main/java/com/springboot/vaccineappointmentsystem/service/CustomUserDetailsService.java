package com.springboot.vaccineappointmentsystem.service;

import com.springboot.vaccineappointmentsystem.repository.SysUserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomUserDetailsService implements UserDetailsService {

    @Autowired
    private SysUserRepository sysUserRepository;

    @Autowired(required = false)
    private AuthAccountLookupService accountLookupService;

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String account) throws UsernameNotFoundException {
        if (accountLookupService != null) {
            return accountLookupService.findUserByAccount(account).user()
                    .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        }
        return sysUserRepository.findByUsernameIgnoreCase(account)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }
}
