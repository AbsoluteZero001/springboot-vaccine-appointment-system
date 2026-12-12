package com.springboot.vaccineappointmentsystem.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * 让本地开发（IDEA 直接运行）也能读取项目根目录 {@code .env} 中的邮件配置。
 *
 * <p>背景：{@code .env} 只被 docker compose 使用，IDEA 的 Run Configuration 不会读取它，
 * 导致本地开发必须再单独维护一份环境变量，容易出现“填了 .env 却仍提示邮件服务未配置”。</p>
 *
 * <p>实现约束（刻意保守）：</p>
 * <ul>
 *   <li>只提取 {@code MAIL_} 前缀的键，不会把 .env 里的数据库、JWT、Profile 等配置带进应用；</li>
 *   <li>以最低优先级追加，真实环境变量与命令行参数始终覆盖它；</li>
 *   <li>文件不存在则静默跳过，生产镜像已通过 .dockerignore 排除 .env；</li>
 *   <li>不输出任何配置值到日志，避免泄露授权码。</li>
 * </ul>
 */
public class DotEnvMailEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String SOURCE_NAME = "localDotEnvMail";
    private static final String MAIL_PREFIX = "MAIL_";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Path envFile = Paths.get(".env");
        if (!Files.isRegularFile(envFile)) {
            return;
        }

        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(envFile, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (Exception e) {
            return; // 读取失败时退化为纯环境变量模式，不影响启动
        }

        Map<String, Object> mailProperties = new HashMap<>();
        for (String key : properties.stringPropertyNames()) {
            if (key.startsWith(MAIL_PREFIX)) {
                mailProperties.put(key, properties.getProperty(key, ""));
            }
        }
        if (mailProperties.isEmpty()) {
            return;
        }

        // addLast：优先级最低，OS 环境变量 / 命令行参数 / application.yml 均可覆盖
        if (environment.getPropertySources().get(SOURCE_NAME) == null) {
            environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, mailProperties));
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
