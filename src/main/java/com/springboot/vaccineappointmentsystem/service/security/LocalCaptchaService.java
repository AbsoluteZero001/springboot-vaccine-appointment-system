package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * 本地后端图形验证码服务（国内网络备选人机验证通道）。
 *
 * <p>安全机制：</p>
 * <ul>
 *   <li>仅使用 Redis 存储加盐 SHA-256 答案摘要，TTL 默认 120 秒；</li>
 *   <li>通过 Lua 脚本原子 GET+DEL 实现一次性消费，严禁重放或并发爆破；</li>
 *   <li>Redis 异常时 fail-closed 抛出 {@link MailSecurityUnavailableException}，绝不降级放行；</li>
 *   <li>严禁向日志写入验证码明文答案或 Redis 存储值。</li>
 * </ul>
 */
@Service
public class LocalCaptchaService {

    private static final Logger log = LoggerFactory.getLogger(LocalCaptchaService.class);
    private static final String CHARSET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int IMAGE_WIDTH = 132;
    private static final int IMAGE_HEIGHT = 44;
    private static final int SALT_BYTES = 16;
    private static final String REDIS_PREFIX = "auth:captcha:";
    private static final String UNAVAILABLE_MSG = "系统人机验证服务暂不可用，请稍后再试";

    private static final DefaultRedisScript<String> CONSUME_CAPTCHA_SCRIPT = new DefaultRedisScript<>(
            "local v = redis.call('GET', KEYS[1]) " +
                    "if v then redis.call('DEL', KEYS[1]) end " +
                    "return v",
            String.class
    );

    private final SecureRandom random = new SecureRandom();

    @Autowired(required = false)
    private StringRedisTemplate redisTemplate;

    @Autowired(required = false)
    private SecurityProperties securityProperties;

    @Autowired
    public LocalCaptchaService() {
    }

    LocalCaptchaService(StringRedisTemplate redisTemplate, SecurityProperties securityProperties) {
        this.redisTemplate = redisTemplate;
        this.securityProperties = securityProperties;
    }

    public record CaptchaChallenge(String captchaId, String imageBase64, long expireSeconds) {
    }

    public boolean isEnabled() {
        return securityProperties == null || securityProperties.getCaptcha().isEnabled();
    }

    /**
     * 生成一次性图形验证码并写入 Redis 安全摘要。
     */
    public CaptchaChallenge generateCaptcha() {
        int codeLen = securityProperties != null
                ? Math.max(4, Math.min(8, securityProperties.getCaptcha().getCodeLength()))
                : 4;
        long expireSec = securityProperties != null
                ? Math.max(30L, securityProperties.getCaptcha().getExpireSeconds())
                : 120L;

        String answer = generateCode(codeLen);
        String captchaId = UUID.randomUUID().toString();
        String saltHex = generateSaltHex();
        String digestHex = sha256Hex(saltHex, captchaId, answer);
        long expireAt = System.currentTimeMillis() + expireSec * 1000L;
        String stored = saltHex + "|" + digestHex + "|" + expireAt;

        if (redisTemplate == null) {
            log.error("本地图形验证码存储 Redis 未就绪，拒绝签发验证码");
            throw new MailSecurityUnavailableException(UNAVAILABLE_MSG);
        }
        try {
            redisTemplate.opsForValue().set(REDIS_PREFIX + captchaId, stored, Duration.ofSeconds(expireSec));
        } catch (Exception e) {
            log.error("Redis 保存图形验证码失败，触发 fail-closed 拒绝 reason={}", e.getMessage());
            throw new MailSecurityUnavailableException(UNAVAILABLE_MSG, e);
        }

        String imageBase64 = renderImageDataUrl(answer);
        return new CaptchaChallenge(captchaId, imageBase64, expireSec);
    }

    /**
     * 原子消费并校验本地图形验证码（无论成功与否均一次性作废）。
     */
    public boolean verifyAndConsume(String captchaId, String rawAnswer) {
        if (captchaId == null || captchaId.isBlank() || rawAnswer == null || rawAnswer.isBlank()) {
            return false;
        }
        String cleanId = captchaId.trim();
        if (cleanId.length() > 64) {
            return false;
        }
        String cleanAnswer = rawAnswer.trim().toUpperCase(Locale.ROOT);

        if (redisTemplate == null) {
            log.error("本地图形验证码校验时 Redis 未就绪，触发 fail-closed 拒绝");
            throw new MailSecurityUnavailableException(UNAVAILABLE_MSG);
        }

        String rawStored;
        try {
            rawStored = redisTemplate.execute(
                    CONSUME_CAPTCHA_SCRIPT,
                    Collections.singletonList(REDIS_PREFIX + cleanId)
            );
        } catch (Exception e) {
            log.error("Redis 校验图形验证码失败，触发 fail-closed 拒绝 reason={}", e.getMessage());
            throw new MailSecurityUnavailableException(UNAVAILABLE_MSG, e);
        }

        if (rawStored == null || rawStored.isBlank()) {
            return false;
        }
        String[] parts = rawStored.split("\\|");
        if (parts.length != 3) {
            return false;
        }
        try {
            long expireAt = Long.parseLong(parts[2]);
            if (System.currentTimeMillis() >= expireAt) {
                return false;
            }
        } catch (NumberFormatException e) {
            return false;
        }

        String expectedHash = sha256Hex(parts[0], cleanId, cleanAnswer);
        return MessageDigest.isEqual(
                expectedHash.getBytes(StandardCharsets.US_ASCII),
                parts[1].getBytes(StandardCharsets.US_ASCII)
        );
    }

    private String generateCode(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(CHARSET.charAt(random.nextInt(CHARSET.length())));
        }
        return sb.toString();
    }

    private String generateSaltHex() {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return HexFormat.of().formatHex(salt);
    }

    private String sha256Hex(String saltHex, String captchaId, String normalizedAnswer) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = saltHex + ":" + captchaId + ":" + normalizedAnswer;
            return HexFormat.of().formatHex(md.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private String renderImageDataUrl(String code) {
        System.setProperty("java.awt.headless", "true");
        BufferedImage image = new BufferedImage(IMAGE_WIDTH, IMAGE_HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(244, 248, 252));
            g.fillRect(0, 0, IMAGE_WIDTH, IMAGE_HEIGHT);

            // 干扰线与噪点
            for (int i = 0; i < 6; i++) {
                g.setColor(new Color(140 + random.nextInt(80), 160 + random.nextInt(70), 190 + random.nextInt(55)));
                int x1 = random.nextInt(IMAGE_WIDTH);
                int y1 = random.nextInt(IMAGE_HEIGHT);
                int x2 = random.nextInt(IMAGE_WIDTH);
                int y2 = random.nextInt(IMAGE_HEIGHT);
                g.drawLine(x1, y1, x2, y2);
            }
            for (int i = 0; i < 40; i++) {
                g.setColor(new Color(170 + random.nextInt(60), 170 + random.nextInt(60), 190 + random.nextInt(50)));
                g.fillRect(random.nextInt(IMAGE_WIDTH), random.nextInt(IMAGE_HEIGHT), 2, 2);
            }

            Font font = new Font(Font.SANS_SERIF, Font.BOLD, 26);
            g.setFont(font);
            int charStep = (IMAGE_WIDTH - 24) / Math.max(1, code.length());
            for (int i = 0; i < code.length(); i++) {
                g.setColor(new Color(20 + random.nextInt(70), 60 + random.nextInt(90), 140 + random.nextInt(90)));
                double angle = (random.nextDouble() - 0.5) * 0.45;
                int x = 14 + i * charStep;
                int y = 30 + random.nextInt(5) - 2;
                g.rotate(angle, x, y);
                g.drawString(String.valueOf(code.charAt(i)), x, y);
                g.rotate(-angle, x, y);
            }
        } finally {
            g.dispose();
        }

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", baos);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (Exception e) {
            throw new IllegalStateException("Failed to render captcha image", e);
        }
    }
}
