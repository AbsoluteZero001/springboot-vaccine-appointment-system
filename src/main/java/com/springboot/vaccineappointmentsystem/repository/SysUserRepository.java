package com.springboot.vaccineappointmentsystem.repository;

import com.springboot.vaccineappointmentsystem.entity.SysUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SysUserRepository extends JpaRepository<SysUser, Long> {
    Optional<SysUser> findByUsername(String username);

    Optional<SysUser> findByUsernameIgnoreCase(String username);

    Optional<SysUser> findByPhone(String phone);

    Optional<SysUser> findByEmail(String email);

    Optional<SysUser> findByEmailIgnoreCase(String email);

    List<SysUser> findByRole(String role);

    long countByRole(String role);

    long countByRoleAndEmailVerified(String role, Integer emailVerified);

    long countByRoleAndEmailVerifiedNot(String role, Integer emailVerified);

    long countByRoleAndCreateTimeGreaterThanEqual(String role, LocalDateTime start);

    long countByEmailVerified(Integer emailVerified);

    long countByEmailVerifiedNot(Integer emailVerified);

    long countByCreateTimeGreaterThanEqual(LocalDateTime start);

    boolean existsByUsername(String username);

    boolean existsByUsernameIgnoreCase(String username);

    boolean existsByPhone(String phone);

    boolean existsByEmail(String email);

    boolean existsByEmailIgnoreCase(String email);
}
