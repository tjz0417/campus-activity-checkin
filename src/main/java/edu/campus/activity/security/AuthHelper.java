package edu.campus.activity.security;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.Role;
import edu.campus.activity.model.User;
import edu.campus.activity.repository.UserRepository;
import edu.campus.activity.service.AuditLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Optional;

@Component
public class AuthHelper {

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;

    public AuthHelper(JwtService jwtService, UserRepository userRepository, AuditLogService auditLogService) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
    }

    public Optional<AuthenticatedUser> resolveOptional(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return Optional.empty();
        }
        String token = header.substring(7).trim();
        Optional<JwtService.TokenClaims> claimsOpt = jwtService.verifyToken(token);
        if (claimsOpt.isEmpty()) {
            return Optional.empty();
        }
        JwtService.TokenClaims claims = claimsOpt.get();
        Optional<User> userOpt = userRepository.findById(claims.userId());
        if (userOpt.isEmpty() || !userOpt.get().isEnabled()) {
            return Optional.empty();
        }
        User user = userOpt.get();
        return Optional.of(new AuthenticatedUser(
                user.getId(),
                user.getUsername(),
                user.getFullName(),
                user.getRole(),
                extractClientIp(request)
        ));
    }

    public AuthenticatedUser requireAuth(HttpServletRequest request) {
        return resolveOptional(request).orElseThrow(() -> {
            auditLogService.record("UNAUTHENTICATED_ACCESS", "WARN", "anonymous", "NONE",
                    extractClientIp(request), request.getMethod() + " " + request.getRequestURI(),
                    "未登录或无效 Token 访问受保护接口");
            return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "请先登录或登录已过期");
        });
    }

    public AuthenticatedUser requireRole(HttpServletRequest request, Role... allowedRoles) {
        AuthenticatedUser user = requireAuth(request);
        boolean matched = Arrays.stream(allowedRoles).anyMatch(r -> r == user.role());
        if (!matched) {
            auditLogService.record("PRIVILEGE_ESCALATION_BLOCKED", "HIGH", user.username(), user.role().name(),
                    user.clientIp(), request.getMethod() + " " + request.getRequestURI(),
                    "越权访问拦截：需要角色 " + Arrays.toString(allowedRoles) + "，实际角色 " + user.role());
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "权限不足，禁止越权操作");
        }
        return user;
    }

    public String extractClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "unknown";
    }
}
