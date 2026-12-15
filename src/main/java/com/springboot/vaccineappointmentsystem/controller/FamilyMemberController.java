package com.springboot.vaccineappointmentsystem.controller;

import com.springboot.vaccineappointmentsystem.entity.FamilyMember;
import com.springboot.vaccineappointmentsystem.service.FamilyMemberService;
import com.springboot.vaccineappointmentsystem.service.security.AuthSecurityHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/family-members")
public class FamilyMemberController {

    @Autowired
    private FamilyMemberService familyMemberService;

    @Autowired(required = false)
    private AuthSecurityHelper authSecurityHelper;

    private void requireOwnerOrAdmin(Long userId) {
        if (authSecurityHelper != null) {
            authSecurityHelper.requireOwnerOrAdmin(SecurityContextHolder.getContext().getAuthentication(), userId);
        }
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<List<FamilyMember>> getMembers(@PathVariable Long userId) {
        requireOwnerOrAdmin(userId);
        return ResponseEntity.ok(familyMemberService.getMembersByUser(userId));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getMember(@PathVariable Long id) {
        return familyMemberService.getMemberById(id)
                .<ResponseEntity<?>>map(member -> {
                    requireOwnerOrAdmin(member.getUser().getId());
                    return ResponseEntity.ok(member);
                })
                .orElseGet(() -> {
                    Map<String, String> error = new HashMap<>();
                    error.put("error", "家庭成员不存在");
                    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error);
                });
    }

    @PostMapping
    public ResponseEntity<?> addMember(@RequestBody Map<String, Object> payload) {
        try {
            Long userId = Long.valueOf(payload.get("userId").toString());
            requireOwnerOrAdmin(userId);
            FamilyMember member = new FamilyMember();
            member.setName(payload.get("name").toString());
            member.setIdCard(payload.get("idCard") != null ? payload.get("idCard").toString() : null);
            member.setPhone(payload.get("phone") != null ? payload.get("phone").toString() : null);
            member.setRemark(payload.get("remark") != null ? payload.get("remark").toString() : null);
            FamilyMember saved = familyMemberService.addMember(userId, member);
            return ResponseEntity.status(HttpStatus.CREATED).body(saved);
        } catch (AccessDeniedException e) {
            throw e;
        } catch (RuntimeException e) {
            Map<String, String> error = new HashMap<>();
            error.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(error);
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateMember(@PathVariable Long id, @RequestBody Map<String, Object> payload) {
        try {
            Long userId = Long.valueOf(payload.get("userId").toString());
            requireOwnerOrAdmin(userId);
            FamilyMember details = new FamilyMember();
            details.setName(payload.get("name").toString());
            details.setIdCard(payload.get("idCard") != null ? payload.get("idCard").toString() : null);
            details.setPhone(payload.get("phone") != null ? payload.get("phone").toString() : null);
            details.setRemark(payload.get("remark") != null ? payload.get("remark").toString() : null);
            return ResponseEntity.ok(familyMemberService.updateMember(id, userId, details));
        } catch (AccessDeniedException e) {
            throw e;
        } catch (RuntimeException e) {
            Map<String, String> error = new HashMap<>();
            error.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(error);
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteMember(@PathVariable Long id, @RequestParam Long userId) {
        try {
            requireOwnerOrAdmin(userId);
            familyMemberService.deleteMember(id, userId);
            Map<String, String> msg = new HashMap<>();
            msg.put("message", "已删除");
            return ResponseEntity.ok(msg);
        } catch (AccessDeniedException e) {
            throw e;
        } catch (RuntimeException e) {
            Map<String, String> error = new HashMap<>();
            error.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(error);
        }
    }
}
