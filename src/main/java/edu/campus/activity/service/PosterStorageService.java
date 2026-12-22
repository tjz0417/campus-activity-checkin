package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.security.AuthenticatedUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class PosterStorageService {

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp");
    private static final long MAX_BYTES = 5L * 1024 * 1024;

    private final Path uploadDir;
    private final AuditLogService auditLogService;

    public PosterStorageService(@Value("${app.upload.dir:./uploads/posters}") String uploadDir,
                                AuditLogService auditLogService) {
        this.uploadDir = Paths.get(uploadDir).toAbsolutePath().normalize();
        this.auditLogService = auditLogService;
    }

    public String storePoster(MultipartFile file, AuthenticatedUser user) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_FILE", "请选择要上传的海报图片");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "FILE_TOO_LARGE", "海报文件不能超过 5MB");
        }

        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "";
        String ext = extractExtension(originalName);
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            auditLogService.record("MALICIOUS_FILE_UPLOAD", "HIGH", user.username(), user.role().name(),
                    user.clientIp(), "POST /api/posters/upload",
                    "拒绝非法后缀文件上传: " + originalName);
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_TYPE", "仅支持 JPG / PNG / WEBP 格式的图片海报");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_ERROR", "读取上传文件失败");
        }

        if (!matchesImageMagicBytes(bytes, ext)) {
            auditLogService.record("MALICIOUS_FILE_UPLOAD", "HIGH", user.username(), user.role().name(),
                    user.clientIp(), "POST /api/posters/upload",
                    "拒绝伪造后缀/魔数校验失败的文件上传: " + originalName);
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IMAGE_SIGNATURE", "文件内容校验失败，疑似伪造图片文件，已拦截并记录审计日志");
        }

        try {
            Files.createDirectories(uploadDir);
            String safeFileName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
            Path target = uploadDir.resolve(safeFileName);
            Files.write(target, bytes);
            return "/uploads/posters/" + safeFileName;
        } catch (IOException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "UPLOAD_ERROR", "保存海报文件失败");
        }
    }

    private String extractExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        if (idx < 0 || idx == filename.length() - 1) {
            return "";
        }
        return filename.substring(idx + 1).toLowerCase(Locale.ROOT);
    }

    private boolean matchesImageMagicBytes(byte[] data, String ext) {
        if (data.length < 12) {
            return false;
        }
        return switch (ext) {
            case "jpg", "jpeg" -> (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF;
            case "png" -> (data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47
                    && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A;
            case "webp" -> data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                    && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
            default -> false;
        };
    }

    public Path getUploadDir() {
        return uploadDir;
    }
}
