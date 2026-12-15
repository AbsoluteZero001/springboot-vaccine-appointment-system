package com.springboot.vaccineappointmentsystem.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JWT 刷新令牌会话存储与 Access Token 吊销黑名单（优先 Redis，降级内存）。
 */
@Service
public class TokenSessionService {

    private static final Logger log = LoggerFactory.getLogger(TokenSessionService.class);
    private static final int MAX_LOCAL_ENTRIES = 10_000;

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    private final ConcurrentHashMap<String, LocalEntry> localRefreshTokens = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> localRevokedAccessTokens = new ConcurrentHashMap<>();

    public void storeRefreshToken(String tokenId, Long userId, String rawRefreshToken, long ttlMs) {
        if (tokenId == null || rawRefreshToken == null || ttlMs <= 0) {
            return;
        }
        String value = userId + ":" + sha256Hex(rawRefreshToken);
        String key = "auth:refresh:" + tokenId;
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, value, Duration.ofMillis(ttlMs));
                return;
            } catch (Exception e) {
                log.debug("Redis storeRefreshToken 降级: {}", e.getMessage());
            }
        }
        cleanupLocal();
        localRefreshTokens.put(key, new LocalEntry(value, System.currentTimeMillis() + ttlMs));
    }

    /**
     * 校验并一次性消费刷新令牌（防止旧 refreshToken 被重放）。
     */
    public boolean consumeRefreshToken(String tokenId, Long userId, String rawRefreshToken) {
        if (tokenId == null || userId == null || rawRefreshToken == null) {
            return false;
        }
        String key = "auth:refresh:" + tokenId;
        String expected = userId + ":" + sha256Hex(rawRefreshToken);

        if (redisTemplate != null) {
            try {
                String stored = redisTemplate.opsForValue().getAndDelete(key);
                if (stored == null) {
                    return false;
                }
                return MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.US_ASCII),
                        stored.getBytes(StandardCharsets.US_ASCII)
                );
            } catch (Exception e) {
                log.debug("Redis consumeRefreshToken 降级: {}", e.getMessage());
            }
        }

        LocalEntry entry = localRefreshTokens.remove(key);
        if (entry == null || System.currentTimeMillis() >= entry.expireAt) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                entry.value.getBytes(StandardCharsets.US_ASCII)
        );
    }

    public void deleteRefreshToken(String tokenId) {
        if (tokenId == null || tokenId.isBlank()) {
            return;
        }
        String key = "auth:refresh:" + tokenId;
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(key);
            } catch (Exception e) {
                log.debug("Redis deleteRefreshToken 降级: {}", e.getMessage());
            }
        }
        localRefreshTokens.remove(key);
    }

    public void revokeAccessToken(String jti, long remainingTtlMs) {
        if (jti == null || jti.isBlank() || remainingTtlMs <= 0) {
            return;
        }
        String key = "auth:revoked:" + jti;
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, "1", Duration.ofMillis(remainingTtlMs));
                return;
            } catch (Exception e) {
                log.debug("Redis revokeAccessToken 降级: {}", e.getMessage());
            }
        }
        cleanupLocal();
        localRevokedAccessTokens.put(key, System.currentTimeMillis() + remainingTtlMs);
    }

    public boolean isAccessTokenRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        String key = "auth:revoked:" + jti;
        if (redisTemplate != null) {
            try {
                return Boolean.TRUE.equals(redisTemplate.hasKey(key));
            } catch (Exception e) {
                log.debug("Redis isAccessTokenRevoked 降级: {}", e.getMessage());
            }
        }
        Long exp = localRevokedAccessTokens.get(key);
        if (exp == null) {
            return false;
        }
        if (System.currentTimeMillis() >= exp) {
            localRevokedAccessTokens.remove(key);
            return false;
        }
        return true;
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private void cleanupLocal() {
        long now = System.currentTimeMillis();
        if (localRefreshTokens.size() > MAX_LOCAL_ENTRIES) {
            localRefreshTokens.entrySet().removeIf(e -> now >= e.getValue().expireAt);
        }
        if (localRevokedAccessTokens.size() > MAX_LOCAL_ENTRIES) {
            localRevokedAccessTokens.entrySet().removeIf(e -> now >= e.getValue());
        }
    }

    private record LocalEntry(String value, long expireAt) {
    }
}
