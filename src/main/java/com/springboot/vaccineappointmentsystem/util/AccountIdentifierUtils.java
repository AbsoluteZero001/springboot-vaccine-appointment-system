package com.springboot.vaccineappointmentsystem.util;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 统一账号标识规范化、格式校验与脱敏工具。
 *
 * <p>支持用户名、邮箱、中国大陆手机号三种登录账号的自动识别与规范化，
 * 防止大小写或空白差异导致重复账号或跨字段冲突。</p>
 */
public final class AccountIdentifierUtils {

    public enum AccountType {
        USERNAME,
        EMAIL,
        PHONE
    }

    public static final Pattern EMAIL_PATTERN = Pattern.compile(
            "^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9](?:[A-Za-z0-9\\-]*[A-Za-z0-9])?"
                    + "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9\\-]*[A-Za-z0-9])?)*"
                    + "\\.(?:[A-Za-z]{2,}|xn--[A-Za-z0-9]+)$");

    public static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    /** 用户名允许字母、数字、下划线、点、短横线及中文（2-50位），禁止 @ 与空白，防止跨字段冲突与注入 */
    public static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_.\\-\\u4e00-\\u9fa5]{2,50}$");

    private AccountIdentifierUtils() {
    }

    public static String normalizeUsername(String rawUsername) {
        return rawUsername == null ? "" : rawUsername.trim();
    }

    public static boolean isValidUsername(String username) {
        if (username == null || username.isEmpty()) {
            return false;
        }
        if (username.contains("@") || isValidPhone(normalizePhone(username))) {
            return false;
        }
        return USERNAME_PATTERN.matcher(username).matches();
    }

    public static String normalizeEmail(String rawEmail) {
        return rawEmail == null ? "" : rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    public static boolean isValidEmail(String email) {
        return email != null && email.length() <= 100 && EMAIL_PATTERN.matcher(email).matches();
    }

    /**
     * 规范化手机号：去除空格、短横线与括号；若以 +86 / 0086 / 86 开头且剩余为 11 位大陆手机号，则剥离区号。
     * 空值返回 null，避免数据库唯一索引在空字符串上产生冲突。
     */
    public static String normalizePhone(String rawPhone) {
        if (rawPhone == null) {
            return null;
        }
        String cleaned = rawPhone.trim().replaceAll("[\\s\\-()]", "");
        if (cleaned.isEmpty()) {
            return null;
        }
        if (cleaned.startsWith("+86") && cleaned.length() == 14) {
            String rest = cleaned.substring(3);
            if (PHONE_PATTERN.matcher(rest).matches()) {
                return rest;
            }
        } else if (cleaned.startsWith("0086") && cleaned.length() == 15) {
            String rest = cleaned.substring(4);
            if (PHONE_PATTERN.matcher(rest).matches()) {
                return rest;
            }
        } else if (cleaned.startsWith("86") && cleaned.length() == 13) {
            String rest = cleaned.substring(2);
            if (PHONE_PATTERN.matcher(rest).matches()) {
                return rest;
            }
        }
        return cleaned;
    }

    public static boolean isValidPhone(String phone) {
        return phone != null && PHONE_PATTERN.matcher(phone).matches();
    }

    /** 根据输入内容自动识别登录账号类型（邮箱 / 手机号 / 用户名）。 */
    public static AccountType detectAccountType(String rawAccount) {
        if (rawAccount == null) {
            return AccountType.USERNAME;
        }
        String trimmed = rawAccount.trim();
        if (trimmed.contains("@")) {
            return AccountType.EMAIL;
        }
        String normalizedPhone = normalizePhone(trimmed);
        if (isValidPhone(normalizedPhone)) {
            return AccountType.PHONE;
        }
        return AccountType.USERNAME;
    }

    public static String maskEmail(String rawEmail) {
        String email = normalizeEmail(rawEmail);
        int at = email.indexOf('@');
        if (at <= 0) {
            return email;
        }
        String local = email.substring(0, at);
        String domain = email.substring(at);
        if (local.length() <= 1) {
            return "*" + domain;
        }
        if (local.length() == 2) {
            return local.charAt(0) + "*" + domain;
        }
        return local.charAt(0) + "***" + local.charAt(local.length() - 1) + domain;
    }

    public static String maskPhone(String rawPhone) {
        String phone = normalizePhone(rawPhone);
        if (phone == null || phone.length() < 7) {
            return "<empty>";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    public static String maskAccount(String rawAccount) {
        if (rawAccount == null || rawAccount.isBlank()) {
            return "<empty>";
        }
        AccountType type = detectAccountType(rawAccount);
        return switch (type) {
            case EMAIL -> maskEmail(rawAccount);
            case PHONE -> maskPhone(rawAccount);
            case USERNAME -> {
                String u = rawAccount.trim();
                if (u.length() <= 2) {
                    yield u.charAt(0) + "*";
                }
                yield u.charAt(0) + "***" + u.charAt(u.length() - 1);
            }
        };
    }
}
