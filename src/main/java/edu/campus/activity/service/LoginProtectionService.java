package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Login brute-force protection: locks an account temporarily after N consecutive password failures.
 */
@Service
public class LoginProtectionService {

    private final int maxFailures;
    private final long lockDurationMs;
    private final ConcurrentHashMap<String, FailureState> states = new ConcurrentHashMap<>();
    private final AuditLogService auditLogService;

    public LoginProtectionService(
            @Value("${app.security.login-max-failures:5}") int maxFailures,
            @Value("${app.security.login-lock-minutes:5}") long lockMinutes,
            AuditLogService auditLogService) {
        this.maxFailures = Math.max(3, maxFailures);
        this.lockDurationMs = Math.max(1L, lockMinutes) * 60_000L;
        this.auditLogService = auditLogService;
    }

    public void checkNotLocked(String username, String clientIp) {
        FailureState state = states.get(username);
        if (state == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (state.lockedUntil > now) {
            long remainSec = Math.max(1, (state.lockedUntil - now) / 1000);
            auditLogService.record("LOGIN_LOCKED_REJECT", "HIGH", username, "UNKNOWN", clientIp,
                    "POST /api/auth/login", "账号处于防撞库锁定期，剩余 " + remainSec + " 秒");
            throw new ApiException(HttpStatus.LOCKED, "ACCOUNT_LOCKED",
                    "密码连续错误次数过多，账号已临时锁定（剩余 " + remainSec + " 秒）");
        }
        if (state.lockedUntil > 0 && state.lockedUntil <= now) {
            states.remove(username);
        }
    }

    public void recordFailure(String username, String clientIp) {
        FailureState state = states.compute(username, (k, prev) -> {
            long now = System.currentTimeMillis();
            if (prev == null || (prev.lockedUntil > 0 && prev.lockedUntil <= now)) {
                return new FailureState(1, 0L);
            }
            int nextCount = prev.failures + 1;
            long lockUntil = nextCount >= maxFailures ? (now + lockDurationMs) : 0L;
            return new FailureState(nextCount, lockUntil);
        });

        if (state.lockedUntil > 0) {
            auditLogService.record("LOGIN_BRUTE_FORCE_LOCKOUT", "HIGH", username, "UNKNOWN", clientIp,
                    "POST /api/auth/login", "连续登录失败 " + state.failures + " 次，触发账号锁定保护");
        }
    }

    public void clear(String username) {
        states.remove(username);
    }

    public int getMaxFailures() {
        return maxFailures;
    }

    private record FailureState(int failures, long lockedUntil) {}
}
