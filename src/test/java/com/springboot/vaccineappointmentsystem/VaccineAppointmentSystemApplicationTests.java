package com.springboot.vaccineappointmentsystem;

import com.springboot.vaccineappointmentsystem.service.MailService;
import com.springboot.vaccineappointmentsystem.service.mail.TencentCloudEmailProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@SpringBootTest
class VaccineAppointmentSystemApplicationTests {

	@Autowired
	private MailService mailService;

	@Autowired
	private TencentCloudEmailProvider tencentCloudEmailProvider;

	@Test
	void contextLoads() {
		assertNotNull(tencentCloudEmailProvider);
		assertEquals("tencent", mailService.getActiveProviderType());
	}

}
