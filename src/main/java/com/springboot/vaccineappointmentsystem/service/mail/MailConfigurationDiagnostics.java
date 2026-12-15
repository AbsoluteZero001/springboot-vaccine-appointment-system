package com.springboot.vaccineappointmentsystem.service.mail;

import com.springboot.vaccineappointmentsystem.service.MailService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 应用启动后输出脱敏的邮件配置完整性自检日志。
 *
 * <p>仅输出激活的发件方式、配置文件/环境变量来源提示、布尔配置状态与缺失字段名，
 * 绝不输出任何 SecretId、SecretKey、密码、授权码或验证码内容。</p>
 */
@Component
public class MailConfigurationDiagnostics {

    private static final Logger log = LoggerFactory.getLogger(MailConfigurationDiagnostics.class);

    private final MailService mailService;
    private final Environment environment;

    public MailConfigurationDiagnostics(MailService mailService, Environment environment) {
        this.mailService = mailService;
        this.environment = environment;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        logConfigurationSummary();
    }

    public void logConfigurationSummary() {
        if (mailService == null) {
            return;
        }
        Map<String, Object> status = mailService.getConfigurationStatus();
        boolean enabled = Boolean.TRUE.equals(status.get("enabled"));
        String provider = String.valueOf(status.getOrDefault("activeProvider", ""));
        boolean configured = Boolean.TRUE.equals(status.get("configured"));
        Object missingObj = status.get("missingFields");
        String missing = missingObj instanceof List<?> list && !list.isEmpty()
                ? String.join(",", list.stream().map(String::valueOf).toList())
                : "none";

        String profiles = resolveProfiles();
        boolean dotEnvLoaded = isDotEnvMailLoaded();

        if (!enabled) {
            log.info("邮件服务配置自检: enabled=false provider={} profiles={} dotEnvMailLoaded={}（当前环境已显式关闭发信）",
                    provider, profiles, dotEnvLoaded);
            return;
        }

        Object detailsObj = status.get("details");
        if (configured) {
            log.info("邮件服务配置自检通过: enabled=true provider={} configured=true profiles={} dotEnvMailLoaded={} details={}",
                    provider, profiles, dotEnvLoaded, detailsObj);
        } else {
            log.warn("邮件服务配置不完整: enabled=true provider={} configured=false missing={} profiles={} dotEnvMailLoaded={}（线上请检查 /etc/vaccine-appointment-system.env 与 systemd EnvironmentFile；本地请检查 .env）",
                    provider, missing, profiles, dotEnvLoaded);
        }
    }

    private String resolveProfiles() {
        if (environment == null) {
            return "default";
        }
        String[] active = environment.getActiveProfiles();
        return active.length == 0 ? "default" : String.join(",", active);
    }

    private boolean isDotEnvMailLoaded() {
        if (environment instanceof ConfigurableEnvironment configurable) {
            return configurable.getPropertySources().contains("localDotEnvMail");
        }
        return false;
    }
}
