package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientIpResolverTest {

    private ClientIpResolver resolver;

    @BeforeEach
    void setUp() {
        SecurityProperties props = new SecurityProperties();
        props.setTrustedProxies(List.of("127.0.0.1/32", "::1/128", "172.16.0.0/12"));
        resolver = new ClientIpResolver(props);
    }

    @Test
    void ignoresSpoofedHeadersFromUntrustedDirectCaller() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("203.0.113.45");
        req.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");
        req.addHeader("X-Real-IP", "9.9.9.9");

        assertEquals("203.0.113.45", resolver.resolve(req));
    }

    @Test
    void resolvesClientIpRightToLeftFromTrustedNginxProxyIgnoringClientSpoof() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("172.18.0.10"); // Docker Nginx 内网可信代理
        // 客户端自带伪造 "1.1.1.1"，Nginx 追加真实客户端 "198.51.100.22" 与内部跳点 "127.0.0.1"
        req.addHeader("X-Forwarded-For", "1.1.1.1, 198.51.100.22, 127.0.0.1");

        assertEquals("198.51.100.22", resolver.resolve(req));
    }

    @Test
    void fallsBackToRealIpOrRemoteAddrWhenHeaderInvalid() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("127.0.0.1");
        req.addHeader("X-Forwarded-For", "not-an-ip");
        req.addHeader("X-Real-IP", "198.51.100.77");

        assertEquals("198.51.100.77", resolver.resolve(req));
    }
}
