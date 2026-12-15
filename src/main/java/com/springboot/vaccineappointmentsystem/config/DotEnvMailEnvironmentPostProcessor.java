package com.springboot.vaccineappointmentsystem.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 让本地开发（IDEA 直接运行）也能读取项目根目录 {@code .env} 中的邮件配置。
 *
 * <p>背景：{@code .env} 只被 docker compose 使用，IDEA 的 Run Configuration 不会读取它，
 * 导致本地开发必须再单独维护一份环境变量，容易出现“填了 .env 却仍提示邮件服务不可用”。</p>
 *
 * <p>实现约束（刻意保守）：</p>
 * <ul>
 *   <li>只提取 {@code MAIL_} 与 {@code TENCENT_SES_} 前缀的键，不会把 .env 里的数据库、JWT、Profile 等配置带进应用；</li>
 *   <li>兼容单双引号、行内注释与反斜杠字符，与 Docker Compose 解析行为保持一致；</li>
 *   <li>以最低优先级追加，真实环境变量与命令行参数始终覆盖它；</li>
 *   <li>文件不存在则静默跳过，生产镜像已通过 .dockerignore 排除 .env；</li>
 *   <li>不输出任何配置值到日志，避免泄露授权码。</li>
 * </ul>
 */
public class DotEnvMailEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String SOURCE_NAME = "localDotEnvMail";
    private static final String MAIL_PREFIX = "MAIL_";
    private static final String TENCENT_SES_PREFIX = "TENCENT_SES_";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Path envPath = Paths.get(".env");
        if (!Files.isRegularFile(envPath)) {
            Path parentEnv = Paths.get("..", ".env");
            if (Files.isRegularFile(parentEnv)) {
                envPath = parentEnv;
            }
        }
        loadFromFile(environment, envPath);
    }

    void loadFromFile(ConfigurableEnvironment environment, Path envFile) {
        if (envFile == null || !Files.isRegularFile(envFile)) {
            return;
        }

        List<String> lines;
        try {
            lines = Files.readAllLines(envFile, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return; // 读取失败时退化为纯环境变量模式，不影响启动
        }

        Map<String, Object> mailProperties = parseMailProperties(lines);
        if (mailProperties.isEmpty()) {
            return;
        }

        // addLast：优先级最低，OS 环境变量 / 命令行参数 / application.yml 均可覆盖
        if (environment.getPropertySources().get(SOURCE_NAME) == null) {
            environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, mailProperties));
        }
    }

    static Map<String, Object> parseMailProperties(List<String> lines) {
        Map<String, Object> mailProperties = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            String rawLine = lines.get(i);
            if (i == 0 && !rawLine.isEmpty() && rawLine.charAt(0) == '\uFEFF') {
                rawLine = rawLine.substring(1);
            }
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("export ")) {
                line = line.substring("export ".length()).trim();
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            if (!key.startsWith(MAIL_PREFIX) && !key.startsWith(TENCENT_SES_PREFIX)) {
                continue;
            }
            String rawValue = line.substring(eq + 1);
            mailProperties.put(key, parseEnvValue(rawValue));
        }
        return mailProperties;
    }

    private static String parseEnvValue(String rawValue) {
        String trimmed = rawValue.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        char first = trimmed.charAt(0);
        if (first == '"' || first == '\'') {
            int closing = findClosingQuote(trimmed, first);
            if (closing > 0) {
                return trimmed.substring(1, closing);
            }
        }
        // 未加引号时，仅剥离空白后的行内注释（如 "abc # comment"），保留密码中的 "pass#123"
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) == '#' && i > 0 && Character.isWhitespace(trimmed.charAt(i - 1))) {
                return trimmed.substring(0, i).trim();
            }
        }
        return trimmed;
    }

    private static int findClosingQuote(String value, char quote) {
        for (int i = 1; i < value.length(); i++) {
            if (value.charAt(i) == quote && (quote == '\'' || value.charAt(i - 1) != '\\')) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
