package com.springboot.vaccineappointmentsystem.service.security;

import com.springboot.vaccineappointmentsystem.config.SecurityProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * 客户端真实 IP 解析器。
 *
 * <p>仅当直连 {@code request.getRemoteAddr()} 位于明确配置的 {@code security.trusted-proxies} CIDR 列表中时，
 * 才按从右到左的代理链顺序剥离可信代理跳点并解析 {@code X-Forwarded-For} / {@code X-Real-IP}；
 * 否则一律返回 {@code remoteAddr}，防止客户端伪造请求头绕过 IP 限流。</p>
 */
@Component
public class ClientIpResolver {

    private static final Logger log = LoggerFactory.getLogger(ClientIpResolver.class);

    private final List<CidrBlock> trustedBlocks;

    public ClientIpResolver(SecurityProperties securityProperties) {
        List<CidrBlock> blocks = new ArrayList<>();
        if (securityProperties != null && securityProperties.getTrustedProxies() != null) {
            for (String cidr : securityProperties.getTrustedProxies()) {
                CidrBlock parsed = CidrBlock.parse(cidr);
                if (parsed != null) {
                    blocks.add(parsed);
                }
            }
        }
        this.trustedBlocks = List.copyOf(blocks);
    }

    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = normalizeIpLiteral(request.getRemoteAddr());
        if (remoteAddr == null) {
            return "unknown";
        }
        if (!isTrustedProxy(remoteAddr)) {
            return remoteAddr;
        }

        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] parts = xff.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = normalizeIpLiteral(parts[i]);
                if (candidate == null) {
                    // 遇到非法伪造条目立即停止向左信任，返回当前可信边界
                    break;
                }
                if (!isTrustedProxy(candidate)) {
                    return candidate;
                }
            }
        }

        String realIp = normalizeIpLiteral(request.getHeader("X-Real-IP"));
        if (realIp != null && !isTrustedProxy(realIp)) {
            return realIp;
        }
        return remoteAddr;
    }

    public boolean isTrustedProxy(String ip) {
        InetAddress address = parseAddressWithoutDns(ip);
        if (address == null) {
            return false;
        }
        for (CidrBlock block : trustedBlocks) {
            if (block.matches(address)) {
                return true;
            }
        }
        return false;
    }

    /** 仅接受标准 IPv4/IPv6 字面量，不触发任何 DNS 解析。 */
    static String normalizeIpLiteral(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 64) {
            return null;
        }
        if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() > 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        // 拒绝带端口号的 host:port 或主机名，仅解析纯 IP 字面量
        if (!isLikelyIpLiteral(trimmed)) {
            return null;
        }
        InetAddress addr = parseAddressWithoutDns(trimmed);
        return addr == null ? null : addr.getHostAddress();
    }

    private static boolean isLikelyIpLiteral(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!(Character.digit(c, 16) >= 0 || c == '.' || c == ':')) {
                return false;
            }
        }
        return s.indexOf('.') >= 0 || s.indexOf(':') >= 0;
    }

    private static InetAddress parseAddressWithoutDns(String ip) {
        if (ip == null || !isLikelyIpLiteral(ip)) {
            return null;
        }
        try {
            return InetAddress.getByName(ip);
        } catch (UnknownHostException e) {
            log.debug("无法解析 IP 字面量: {}", ip);
            return null;
        }
    }

    private static final class CidrBlock {
        private final byte[] networkBytes;
        private final int prefixLength;

        private CidrBlock(byte[] networkBytes, int prefixLength) {
            this.networkBytes = networkBytes;
            this.prefixLength = prefixLength;
        }

        static CidrBlock parse(String rawCidr) {
            if (rawCidr == null || rawCidr.isBlank()) {
                return null;
            }
            String trimmed = rawCidr.trim();
            int slash = trimmed.indexOf('/');
            String ipPart = slash > 0 ? trimmed.substring(0, slash).trim() : trimmed;
            InetAddress addr = parseAddressWithoutDns(ipPart);
            if (addr == null) {
                return null;
            }
            byte[] bytes = addr.getAddress();
            int maxBits = bytes.length * 8;
            int prefix = maxBits;
            if (slash > 0) {
                try {
                    prefix = Integer.parseInt(trimmed.substring(slash + 1).trim());
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            if (prefix < 0 || prefix > maxBits) {
                return null;
            }
            return new CidrBlock(bytes, prefix);
        }

        boolean matches(InetAddress candidate) {
            byte[] candBytes = candidate.getAddress();
            if (candBytes.length != networkBytes.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            int remainingBits = prefixLength % 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candBytes[i] != networkBytes[i]) {
                    return false;
                }
            }
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (candBytes[fullBytes] & mask) == (networkBytes[fullBytes] & mask);
            }
            return true;
        }
    }
}
