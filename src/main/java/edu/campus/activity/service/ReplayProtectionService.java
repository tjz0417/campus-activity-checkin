package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anti-Replay Protection using Request Timestamp + One-Time Nonce Cache.
 */
@Service
public class ReplayProtectionService {

    private static final long MAX_SKEW_MS = 60_000L;
    private static final long NONCE_TTL_MS = 120_000L;

    private final ConcurrentHashMap<String, Long> usedNonces = new ConcurrentHashMap<>();
    private final AuditLogService auditLogService;

    public ReplayProtectionService(AuditLogService auditLogService) {
        this.auditLogService = auditLogService;
    }

    public void validateIfPresent(String nonce, String timestampHeader, AuthenticatedUser user, String resource) {
        if ((nonce == null || nonce.isBlank()) && (timestampHeader == null || timestampHeader.isBlank())) {
            return;
        }
        if (nonce == null || nonce.isBlank() || timestampHeader == null || timestampHeader.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REPLAY_HEADERS", "防重放校验头不完整");
        }
        long reqTs;
        try {
            reqTs = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TIMESTAMP", "请求时间戳格式错误");
        }

        long now = System.currentTimeMillis();
        if (Math.abs(now - reqTs) > MAX_SKEW_MS) {
            auditLogService.record("REPLAY_TIMESTAMP_EXPIRED", "HIGH", user.username(), user.role().name(),
                    user.clientIp(), resource,
                    "拦截过期时间戳请求 (skewMs=" + Math.abs(now - reqTs) + ")");
            throw new ApiException(HttpStatus.BAD_REQUEST, "REPLAY_TIMESTAMP_EXPIRED", "请求时间戳已过期，疑似重放攻击已拦截");
        }

        cleanupExpired(now);
        String key = user.userId() + ":" + nonce.trim();
        Long existing = usedNonces.putIfAbsent(key, now);
        if (existing != null) {
            auditLogService.record("REPLAY_ATTACK_DETECTED", "HIGH", user.username(), user.role().name(),
                    user.clientIp(), resource,
                    "检测到重复 Nonce 重放攻击并拦截: " + nonce.trim());
            throw new ApiException(HttpStatus.CONFLICT, "REPLAY_ATTACK_DETECTED", "检测到重复请求重放攻击（Nonce 已使用），已拒绝执行");
        }
    }

    private void cleanupExpired(long now) {
        if (usedNonces.size() < 200) {
            return;
        }
        Iterator<Map.Entry<String, Long>> it = usedNonces.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue() > NONCE_TTL_MS) {
                it.remove();
            }
        }
    }
}
