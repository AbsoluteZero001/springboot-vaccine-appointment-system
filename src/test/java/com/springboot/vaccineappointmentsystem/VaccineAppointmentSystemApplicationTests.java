package com.springboot.vaccineappointmentsystem;

import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.mail.MailConfigurationDiagnostics;
import com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
@ActiveProfiles("test")
class VaccineAppointmentSystemApplicationTests {

	@Autowired
	private MailService mailService;

	@Autowired
	private TencentCloudEmailProvider tencentCloudEmailProvider;

	@Autowired
	private MailConfigurationDiagnostics mailConfigurationDiagnostics;

	@Test
	void contextLoads() {
		assertNotNull(tencentCloudEmailProvider);
		assertNotNull(mailConfigurationDiagnostics);
		assertEquals("tencent", mailService.getActiveProviderType());
		assertFalse(mailService.isConfigured(), "测试环境必须禁用真实腾讯云 SES 发信配置");

		Map<String, Object> status = mailService.getConfigurationStatus();
		assertEquals(Boolean.FALSE, status.get("enabled"));
		assertEquals("tencent", status.get("activeProvider"));
		assertEquals(Boolean.FALSE, status.get("configured"));
		assertEquals(List.of("MAIL_ENABLED=false"), status.get("missingFields"));
	}

}
