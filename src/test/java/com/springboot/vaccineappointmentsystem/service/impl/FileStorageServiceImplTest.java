package com.springboot.vaccineappointmentsystem.service.impl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FileStorageServiceImpl} 安全单元测试：验证白名单校验、魔数检查与路径穿越防护。
 */
class FileStorageServiceImplTest {

    private static final byte[] PNG_BYTES = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D
    };
    private static final byte[] JPEG_BYTES = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0x00, 0x10, 0x4A, 0x46
    };
    private static final byte[] GIF_BYTES = "GIF89a\u0001\u0000".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WEBP_BYTES = "RIFF\u0024\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.US_ASCII);

    @Test
    void storesValidImagesInsideUploadDirectoryAndSupportsSafeLoadAndDelete(@TempDir Path tempDir) throws Exception {
        Path uploadDir = tempDir.resolve("uploads");
        FileStorageServiceImpl service = new FileStorageServiceImpl(uploadDir.toString());

        MockMultipartFile pngFile = new MockMultipartFile("file", "avatar.PNG", "image/png", PNG_BYTES);
        String pngUrl = service.storeFile(pngFile);
        assertTrue(pngUrl.startsWith("/uploads/"));
        assertTrue(pngUrl.endsWith(".png"));

        String storedName = pngUrl.substring("/uploads/".length());
        Path loaded = service.loadFile(storedName);
        assertTrue(Files.isRegularFile(loaded));
        assertEquals(uploadDir.toAbsolutePath().normalize(), loaded.getParent());

        service.deleteFile(storedName);
        assertFalse(Files.exists(loaded));

        // 测试 JPG/GIF/WEBP 及无扩展名文件按 Content-Type 派生安全扩展名
        assertTrue(service.storeFile(new MockMultipartFile("file", "photo.jpeg", "image/jpeg", JPEG_BYTES)).endsWith(".jpeg"));
        assertTrue(service.storeFile(new MockMultipartFile("file", "anim.gif", "image/gif", GIF_BYTES)).endsWith(".gif"));
        assertTrue(service.storeFile(new MockMultipartFile("file", "banner.webp", "image/webp", WEBP_BYTES)).endsWith(".webp"));
        assertTrue(service.storeFile(new MockMultipartFile("file", "blob", "image/png", PNG_BYTES)).endsWith(".png"));
    }

    @Test
    void blocksPathTraversalPayloadsInStoreLoadAndDelete(@TempDir Path tempDir) throws Exception {
        Path uploadDir = tempDir.resolve("uploads");
        Path sensitiveOutsideFile = tempDir.resolve("outside-secret.txt");
        Files.writeString(sensitiveOutsideFile, "do-not-touch", StandardCharsets.UTF_8);

        FileStorageServiceImpl service = new FileStorageServiceImpl(uploadDir.toString());

        for (String maliciousName : new String[]{
                "../../outside-secret.png",
                "..\\..\\outside-secret.png",
                "a.png/../../evil.png",
                "bad..name.png",
                "subdir/avatar.png",
                "subdir\\avatar.png",
                "evil\0.png"
        }) {
            MockMultipartFile malicious = new MockMultipartFile("file", maliciousName, "image/png", PNG_BYTES);
            assertThrows(IllegalArgumentException.class, () -> service.storeFile(malicious),
                    "应当拒绝恶意文件名: " + maliciousName);
        }

        for (String traversalArg : new String[]{
                "../outside-secret.txt",
                "..\\outside-secret.txt",
                "..",
                ".",
                "/etc/passwd",
                "a/b.png",
                "a\\b.png",
                "a\0b.png",
                "",
                "   "
        }) {
            assertThrows(IllegalArgumentException.class, () -> service.loadFile(traversalArg),
                    "loadFile 应当拦截路径穿越: " + traversalArg);
            assertThrows(IllegalArgumentException.class, () -> service.deleteFile(traversalArg),
                    "deleteFile 应当拦截路径穿越: " + traversalArg);
        }

        assertEquals("do-not-touch", Files.readString(sensitiveOutsideFile, StandardCharsets.UTF_8));
    }

    @Test
    void rejectsSvgHtmlScriptsAndFakeMimeImages(@TempDir Path tempDir) throws Exception {
        FileStorageServiceImpl service = new FileStorageServiceImpl(tempDir.resolve("uploads").toString());

        assertThrows(IllegalArgumentException.class, () -> service.storeFile(
                new MockMultipartFile("file", "xss.svg", "image/svg+xml", "<svg onload=alert(1)/>".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class, () -> service.storeFile(
                new MockMultipartFile("file", "xss.svg", "image/png", PNG_BYTES)));
        assertThrows(IllegalArgumentException.class, () -> service.storeFile(
                new MockMultipartFile("file", "shell.jsp", "image/png", PNG_BYTES)));
        assertThrows(IllegalArgumentException.class, () -> service.storeFile(
                new MockMultipartFile("file", "fake.png", "image/png", "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8))));
        assertThrows(IllegalArgumentException.class, () -> service.storeFile(
                new MockMultipartFile("file", "empty.png", "image/png", new byte[0])));
    }
}
