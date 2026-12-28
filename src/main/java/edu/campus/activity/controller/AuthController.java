package edu.campus.activity.controller;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.Role;
import edu.campus.activity.model.User;
import edu.campus.activity.repository.UserRepository;
import edu.campus.activity.security.AuthHelper;
import edu.campus.activity.security.AuthenticatedUser;
import edu.campus.activity.security.JwtService;
import edu.campus.activity.service.AuditLogService;
import edu.campus.activity.service.LoginProtectionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuthHelper authHelper;
    private final AuditLogService auditLogService;
    private final LoginProtectionService loginProtectionService;

    public AuthController(UserRepository userRepository,
                          PasswordEncoder passwordEncoder,
                          JwtService jwtService,
                          AuthHelper authHelper,
                          AuditLogService auditLogService,
                          LoginProtectionService loginProtectionService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.authHelper = authHelper;
        this.auditLogService = auditLogService;
        this.loginProtectionService = loginProtectionService;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest req, HttpServletRequest request) {
        String ip = authHelper.extractClientIp(request);
        String username = req.username().trim();
        loginProtectionService.checkNotLocked(username, ip);

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> {
                    loginProtectionService.recordFailure(username, ip);
                    auditLogService.record("LOGIN_FAILED", "WARN", username, "UNKNOWN", ip,
                            "POST /api/auth/login", "用户名不存在");
                    return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码错误");
                });

        if (!user.isEnabled()) {
            auditLogService.record("LOGIN_BLOCKED", "WARN", user.getUsername(), user.getRole().name(), ip,
                    "POST /api/auth/login", "已禁用账号尝试登录");
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCOUNT_DISABLED", "该账号已被管理员禁用");
        }

        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            loginProtectionService.recordFailure(username, ip);
            auditLogService.record("LOGIN_FAILED", "WARN", user.getUsername(), user.getRole().name(), ip,
                    "POST /api/auth/login", "密码校验失败");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "用户名或密码错误");
        }

        loginProtectionService.clear(username);
        String token = jwtService.generateToken(user);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("success", true);
        res.put("token", token);
        res.put("user", toUserSummary(user));
        return res;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest request) {
        String username = req.username().trim();
        if (userRepository.existsByUsername(username)) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_EXISTS", "该用户名已被注册");
        }

        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setFullName(req.fullName().trim());
        user.setStudentNo(req.studentNo() != null ? req.studentNo().trim() : "");
        user.setDepartment(req.department() != null ? req.department().trim() : "");
        user.setRole(Role.STUDENT);
        user.setEnabled(true);
        user.setCreatedAt(LocalDateTime.now());
        user = userRepository.save(user);

        auditLogService.record("USER_REGISTERED", "INFO", user.getUsername(), Role.STUDENT.name(),
                authHelper.extractClientIp(request), "POST /api/auth/register", "新学生账号注册成功");

        String token = jwtService.generateToken(user);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("success", true);
        res.put("token", token);
        res.put("user", toUserSummary(user));
        return res;
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest request) {
        AuthenticatedUser auth = authHelper.requireAuth(request);
        User user = userRepository.findById(auth.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "用户不存在"));
        return Map.of("success", true, "user", toUserSummary(user));
    }

    private Map<String, Object> toUserSummary(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("username", u.getUsername());
        m.put("fullName", u.getFullName());
        m.put("studentNo", u.getStudentNo());
        m.put("department", u.getDepartment());
        m.put("role", u.getRole().name());
        m.put("enabled", u.isEnabled());
        return m;
    }

    public record LoginRequest(
            @NotBlank(message = "用户名不能为空") String username,
            @NotBlank(message = "密码不能为空") String password
    ) {}

    public record RegisterRequest(
            @NotBlank @Size(min = 3, max = 32) String username,
            @NotBlank @Size(min = 6, max = 64) String password,
            @NotBlank @Size(min = 2, max = 32) String fullName,
            String studentNo,
            String department
    ) {}
}
