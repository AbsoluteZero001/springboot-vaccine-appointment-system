package com.springboot.vaccineappointmentsystem.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class DotEnvMailEnvironmentPostProcessorTest {

    private final DotEnvMailEnvironmentPostProcessor processor = new DotEnvMailEnvironmentPostProcessor();

    @Test
    void loadsMailKeysFromDotEnvAndIgnoresOtherKeys() {
        assumeTrue(Files.isRegularFile(Paths.get(".env")), "本地无 .env 时跳过");

        StandardEnvironment environment = new StandardEnvironment();
        processor.postProcessEnvironment(environment, null);

        PropertySource<?> mailSource = environment.getPropertySources().get("localDotEnvMail");
        assertNotNull(mailSource);
        // .env 中的 MAIL_ 前缀键应被载入（OS 环境变量不存在时由该 PropertySource 提供）
        assertEquals("smtp.exmail.qq.com", mailSource.getProperty("MAIL_HOST"));
        assertEquals("465", mailSource.getProperty("MAIL_PORT"));
        // 非 MAIL_ 前缀的键不得进入 localDotEnvMail，避免把数据库、Profile 等配置带入应用
        assertNull(mailSource.getProperty("DB_HOST"));
        assertNull(mailSource.getProperty("SPRING_PROFILES_ACTIVE"));
    }

    @Test
    void doesNotOverrideHigherPrioritySource() {
        assumeTrue(Files.isRegularFile(Paths.get(".env")), "本地无 .env 时跳过");

        StandardEnvironment environment = new StandardEnvironment();
        // 系统属性优先级高于追加的 .env 来源
        System.setProperty("MAIL_HOST", "smtp.override.example");
        try {
            processor.postProcessEnvironment(environment, null);
            assertEquals("smtp.override.example", environment.getProperty("MAIL_HOST"));
        } finally {
            System.clearProperty("MAIL_HOST");
        }
    }

    @Test
    void parsesQuotesInlineCommentsAndBackslashesCorrectly(@TempDir Path tempDir) throws Exception {
        Path dotEnv = tempDir.resolve(".env");
        Files.writeString(dotEnv, """
                # comment
                DB_HOST=mysql
                JWT_SECRET=do-not-load
                MAIL_PROVIDER=tencent
                TENCENT_SES_SECRET_ID=dummy-test-id-0000
                TENCENT_SES_SECRET_KEY="secret#key\\1" # inline comment
                TENCENT_SES_REGION=ap-guangzhou
                TENCENT_SES_FROM=verify@notify.evezero.cn
                TENCENT_SES_FROM_NAME=疫苗预约
                TENCENT_SES_TEMPLATE_ID=74833
                MAIL_HOST="smtp.gmail.com"
                MAIL_PORT=587
                MAIL_USERNAME='sender@example.com'
                MAIL_PASSWORD="ab cd\\ef#1" # inline comment
                export MAIL_FROM_NAME=疫苗预约系统
                """, StandardCharsets.UTF_8);

        StandardEnvironment environment = new StandardEnvironment();
        processor.loadFromFile(environment, dotEnv);

        // 直接校验 localDotEnvMail PropertySource，避免 CI 运行器系统环境变量（如 DB_HOST=127.0.0.1）干扰断言
        PropertySource<?> mailSource = environment.getPropertySources().get("localDotEnvMail");
        assertNotNull(mailSource);
        assertEquals("tencent", mailSource.getProperty("MAIL_PROVIDER"));
        assertEquals("dummy-test-id-0000", mailSource.getProperty("TENCENT_SES_SECRET_ID"));
        assertEquals("secret#key\\1", mailSource.getProperty("TENCENT_SES_SECRET_KEY"));
        assertEquals("ap-guangzhou", mailSource.getProperty("TENCENT_SES_REGION"));
        assertEquals("verify@notify.evezero.cn", mailSource.getProperty("TENCENT_SES_FROM"));
        assertEquals("疫苗预约", mailSource.getProperty("TENCENT_SES_FROM_NAME"));
        assertEquals("74833", mailSource.getProperty("TENCENT_SES_TEMPLATE_ID"));
        assertEquals("smtp.gmail.com", mailSource.getProperty("MAIL_HOST"));
        assertEquals("587", mailSource.getProperty("MAIL_PORT"));
        assertEquals("sender@example.com", mailSource.getProperty("MAIL_USERNAME"));
        assertEquals("ab cd\\ef#1", mailSource.getProperty("MAIL_PASSWORD"));
        assertEquals("疫苗预约系统", mailSource.getProperty("MAIL_FROM_NAME"));
        assertNull(mailSource.getProperty("DB_HOST"));
        assertNull(mailSource.getProperty("JWT_SECRET"));
    }
}
