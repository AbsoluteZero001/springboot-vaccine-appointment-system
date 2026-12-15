package com.springboot.vaccineappointmentsystem;

import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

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

	@Test
	void contextLoads() {
		assertNotNull(tencentCloudEmailProvider);
		assertEquals("tencent", mailService.getActiveProviderType());
		assertFalse(mailService.isConfigured(), "测试环境必须禁用真实腾讯云 SES 发信配置");
	}

}
