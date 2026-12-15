package com.springboot.vaccineappointmentsystem.service.impl;

import com.springboot.vaccineappointmentsystem.service.FileStorageService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class FileStorageServiceImpl implements FileStorageService {

    /** 仅允许安全光栅图片扩展名（禁止 svg/html/jsp 等可执行或可脚本化格式），并返回常量字面量以彻底隔断路径污点。 */
    private static final Map<String, String> ALLOWED_EXTENSIONS = Map.of(
            ".jpg", ".jpg",
            ".jpeg", ".jpeg",
            ".png", ".png",
            ".gif", ".gif",
            ".webp", ".webp"
    );

    private static final Map<String, String> CONTENT_TYPE_TO_EXTENSION = Map.of(
            "image/jpeg", ".jpg",
            "image/jpg", ".jpg",
            "image/pjpeg", ".jpg",
            "image/png", ".png",
            "image/gif", ".gif",
            "image/webp", ".webp"
    );

    private static final Pattern SAFE_FILENAME_PATTERN =
            Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$");

    private final Path fileStorageLocation;

    public FileStorageServiceImpl(@Value("${app.upload-dir}") String uploadDir) throws IOException {
        this.fileStorageLocation = Paths.get(uploadDir).toAbsolutePath().normalize();
        Files.createDirectories(this.fileStorageLocation);
    }

    @Override
    public String storeFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件不能为空");
        }

        String normalizedContentType = normalizeContentType(file.getContentType());
        if (normalizedContentType == null || !CONTENT_TYPE_TO_EXTENSION.containsKey(normalizedContentType)) {
            throw new IllegalArgumentException("仅允许上传 JPG、JPEG、PNG、GIF、WEBP 格式的图片");
        }

        String safeExtension = resolveSafeExtension(file.getOriginalFilename(), normalizedContentType);
        String fileName = UUID.randomUUID() + safeExtension;
        Path targetLocation = resolveSafeUploadPath(fileName);

        try (InputStream rawStream = file.getInputStream();
             BufferedInputStream bufferedStream = new BufferedInputStream(rawStream)) {
            if (!hasValidImageMagicBytes(bufferedStream)) {
                throw new IllegalArgumentException("文件内容不是有效的图片格式（仅支持 JPG/PNG/GIF/WEBP）");
            }
            Files.copy(bufferedStream, targetLocation, StandardCopyOption.REPLACE_EXISTING);
            return "/uploads/" + fileName;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new RuntimeException("文件存储失败，请稍后再试", ex);
        }
    }

    @Override
    public Path loadFile(String filename) {
        return resolveSafeUploadPath(filename);
    }

    @Override
    public void deleteFile(String filename) {
        try {
            Path filePath = resolveSafeUploadPath(filename);
            if (Files.isSymbolicLink(filePath)) {
                throw new IllegalArgumentException("禁止操作符号链接文件");
            }
            Files.deleteIfExists(filePath);
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new RuntimeException("删除文件失败，请稍后再试", ex);
        }
    }

    private Path resolveSafeUploadPath(String filename) {
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("文件名不能为空");
        }
        String candidate = filename.trim();
        if (candidate.contains("..")
                || candidate.contains("/")
                || candidate.contains("\\")
                || candidate.indexOf('\0') >= 0
                || !SAFE_FILENAME_PATTERN.matcher(candidate).matches()) {
            throw new IllegalArgumentException("非法文件名");
        }

        Path resolved = this.fileStorageLocation.resolve(candidate).normalize();
        if (!resolved.startsWith(this.fileStorageLocation)
                || resolved.equals(this.fileStorageLocation)
                || !this.fileStorageLocation.equals(resolved.getParent())) {
            throw new IllegalArgumentException("非法文件路径：禁止目录穿越");
        }
        return resolved;
    }

    private String resolveSafeExtension(String originalFilename, String normalizedContentType) {
        if (originalFilename == null || originalFilename.isBlank()) {
            return CONTENT_TYPE_TO_EXTENSION.get(normalizedContentType);
        }
        if (originalFilename.contains("..")
                || originalFilename.contains("/")
                || originalFilename.contains("\\")
                || originalFilename.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("非法文件名：禁止包含路径分隔符或目录穿越序列");
        }
        int dotIndex = originalFilename.lastIndexOf('.');
        if (dotIndex < 0) {
            return CONTENT_TYPE_TO_EXTENSION.get(normalizedContentType);
        }
        String rawExt = originalFilename.substring(dotIndex).trim().toLowerCase(Locale.ROOT);
        String allowedExt = ALLOWED_EXTENSIONS.get(rawExt);
        if (allowedExt == null) {
            throw new IllegalArgumentException("不支持的图片扩展名，仅允许 jpg、jpeg、png、gif、webp");
        }
        return allowedExt;
    }

    private String normalizeContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return null;
        }
        int semi = contentType.indexOf(';');
        String base = semi >= 0 ? contentType.substring(0, semi) : contentType;
        return base.trim().toLowerCase(Locale.ROOT);
    }

    private boolean hasValidImageMagicBytes(BufferedInputStream stream) throws IOException {
        stream.mark(16);
        byte[] header = new byte[12];
        int read = stream.read(header, 0, header.length);
        stream.reset();

        if (read < 3) {
            return false;
        }
        // JPEG: FF D8 FF
        if ((header[0] & 0xFF) == 0xFF && (header[1] & 0xFF) == 0xD8 && (header[2] & 0xFF) == 0xFF) {
            return true;
        }
        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (read >= 8
                && (header[0] & 0xFF) == 0x89
                && header[1] == 0x50
                && header[2] == 0x4E
                && header[3] == 0x47
                && header[4] == 0x0D
                && header[5] == 0x0A
                && header[6] == 0x1A
                && header[7] == 0x0A) {
            return true;
        }
        // GIF: GIF87a / GIF89a
        if (read >= 6) {
            String sig6 = new String(header, 0, 6, StandardCharsets.US_ASCII);
            if ("GIF87a".equals(sig6) || "GIF89a".equals(sig6)) {
                return true;
            }
        }
        // WEBP: RIFF....WEBP
        if (read >= 12) {
            String riff = new String(header, 0, 4, StandardCharsets.US_ASCII);
            String webp = new String(header, 8, 4, StandardCharsets.US_ASCII);
            return "RIFF".equals(riff) && "WEBP".equals(webp);
        }
        return false;
    }
}
