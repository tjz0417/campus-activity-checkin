package edu.campus.activity.controller;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.*;
import edu.campus.activity.repository.ActivityCategoryRepository;
import edu.campus.activity.repository.UserRepository;
import edu.campus.activity.security.AuthHelper;
import edu.campus.activity.security.AuthenticatedUser;
import edu.campus.activity.service.ActivityService;
import edu.campus.activity.service.AuditLogService;
import edu.campus.activity.service.LoginProtectionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final ActivityService activityService;
    private final UserRepository userRepository;
    private final ActivityCategoryRepository categoryRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;
    private final LoginProtectionService loginProtectionService;
    private final AuthHelper authHelper;

    public AdminController(ActivityService activityService,
                           UserRepository userRepository,
                           ActivityCategoryRepository categoryRepository,
                           PasswordEncoder passwordEncoder,
                           AuditLogService auditLogService,
                           LoginProtectionService loginProtectionService,
                           AuthHelper authHelper) {
        this.activityService = activityService;
        this.userRepository = userRepository;
        this.categoryRepository = categoryRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditLogService = auditLogService;
        this.loginProtectionService = loginProtectionService;
        this.authHelper = authHelper;
    }

    @GetMapping("/activities")
    public Map<String, Object> listAllActivities(@RequestParam(required = false) String status,
                                                 HttpServletRequest request) {
        AuthenticatedUser admin = authHelper.requireRole(request, Role.ADMIN);
        return Map.of("success", true, "data", activityService.listActivities(null, null, null, status, true, admin));
    }

    @PostMapping("/activities/{id}/status")
    public Map<String, Object> updateActivityStatus(@PathVariable Long id,
                                                    @Valid @RequestBody UpdateStatusRequest req,
                                                    HttpServletRequest request) {
        AuthenticatedUser admin = authHelper.requireRole(request, Role.ADMIN);
        Activity updated = activityService.reviewActivity(id, admin, req.status(), req.remark());
        return Map.of("success", true, "message", "活动状态已更新", "data", updated);
    }

    @GetMapping("/users")
    public Map<String, Object> listUsers(HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        List<Map<String, Object>> users = userRepository.findAllByOrderByIdDesc().stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", u.getId());
            m.put("username", u.getUsername());
            m.put("fullName", u.getFullName());
            m.put("studentNo", u.getStudentNo());
            m.put("department", u.getDepartment());
            m.put("role", u.getRole().name());
            m.put("enabled", u.isEnabled());
            m.put("createdAt", u.getCreatedAt());
            return m;
        }).toList();
        return Map.of("success", true, "data", users);
    }

    @PostMapping("/users")
    public Map<String, Object> createUser(@Valid @RequestBody CreateUserRequest req, HttpServletRequest request) {
        AuthenticatedUser admin = authHelper.requireRole(request, Role.ADMIN);
        String username = req.username().trim();
        if (userRepository.existsByUsername(username)) {
            throw new ApiException(HttpStatus.CONFLICT, "USERNAME_EXISTS", "用户名已存在");
        }
        User u = new User();
        u.setUsername(username);
        u.setPasswordHash(passwordEncoder.encode(req.password()));
        u.setFullName(req.fullName().trim());
        u.setStudentNo(req.studentNo() != null ? req.studentNo().trim() : "");
        u.setDepartment(req.department() != null ? req.department().trim() : "");
        u.setRole(req.role());
        u.setEnabled(true);
        u.setCreatedAt(LocalDateTime.now());
        u = userRepository.save(u);

        auditLogService.record("ADMIN_USER_CREATED", "INFO", admin.username(), admin.role().name(),
                admin.clientIp(), "POST /api/admin/users", "创建账号 " + u.getUsername() + " (" + u.getRole() + ")");
        return Map.of("success", true, "message", "账号创建成功", "userId", u.getId());
    }

    @PutMapping("/users/{id}")
    public Map<String, Object> updateUser(@PathVariable Long id,
                                          @RequestBody UpdateUserRequest req,
                                          HttpServletRequest request) {
        AuthenticatedUser admin = authHelper.requireRole(request, Role.ADMIN);
        User u = userRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "用户不存在"));
        if (u.getId().equals(admin.userId()) && Boolean.FALSE.equals(req.enabled())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CANNOT_DISABLE_SELF", "不能禁用当前登录的管理员账号");
        }
        if (req.enabled() != null) {
            u.setEnabled(req.enabled());
        }
        if (req.role() != null) {
            u.setRole(req.role());
        }
        if (req.fullName() != null && !req.fullName().isBlank()) {
            u.setFullName(req.fullName().trim());
        }
        userRepository.save(u);
        return Map.of("success", true, "message", "账号信息已更新");
    }

    @PostMapping("/users/{username}/unlock")
    public Map<String, Object> unlockUserLogin(@PathVariable String username, HttpServletRequest request) {
        AuthenticatedUser admin = authHelper.requireRole(request, Role.ADMIN);
        loginProtectionService.clear(username);
        auditLogService.record("ADMIN_LOGIN_UNLOCK", "INFO", admin.username(), admin.role().name(),
                admin.clientIp(), "POST /api/admin/users/" + username + "/unlock", "手动解除账号登录锁定: " + username);
        return Map.of("success", true, "message", "已解除账号 " + username + " 的登录锁定");
    }

    @GetMapping("/categories")
    public Map<String, Object> listAllCategories(HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        return Map.of("success", true, "data", categoryRepository.findAllByOrderByIdAsc());
    }

    @PostMapping("/categories")
    public Map<String, Object> createCategory(@Valid @RequestBody CategoryRequest req, HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        String name = req.name().trim();
        if (categoryRepository.existsByName(name)) {
            throw new ApiException(HttpStatus.CONFLICT, "CATEGORY_EXISTS", "分类名称已存在");
        }
        ActivityCategory c = new ActivityCategory();
        c.setName(name);
        c.setDescription(req.description() != null ? req.description().trim() : "");
        c.setEnabled(true);
        c.setCreatedAt(LocalDateTime.now());
        return Map.of("success", true, "data", categoryRepository.save(c));
    }

    @PutMapping("/categories/{id}")
    public Map<String, Object> updateCategory(@PathVariable Long id,
                                              @RequestBody UpdateCategoryRequest req,
                                              HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        ActivityCategory c = categoryRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "分类不存在"));
        if (req.name() != null && !req.name().isBlank()) {
            c.setName(req.name().trim());
        }
        if (req.description() != null) {
            c.setDescription(req.description().trim());
        }
        if (req.enabled() != null) {
            c.setEnabled(req.enabled());
        }
        return Map.of("success", true, "data", categoryRepository.save(c));
    }

    @GetMapping("/stats")
    public Map<String, Object> campusStats(HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        return Map.of("success", true, "data", activityService.getCampusWideStats());
    }

    @GetMapping("/audit-logs")
    public Map<String, Object> auditLogs(HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        return Map.of("success", true, "data", auditLogService.latestLogs());
    }

    @GetMapping("/audit-logs/export")
    public ResponseEntity<byte[]> exportAuditLogsCsv(HttpServletRequest request) {
        authHelper.requireRole(request, Role.ADMIN);
        String csv = activityService.exportAuditLogsCsv();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=security-audit-logs.csv")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    public record UpdateStatusRequest(@NotNull ActivityStatus status, String remark) {}

    public record CreateUserRequest(
            @NotBlank @Size(min = 3, max = 32) String username,
            @NotBlank @Size(min = 6, max = 64) String password,
            @NotBlank String fullName,
            String studentNo,
            String department,
            @NotNull Role role
    ) {}

    public record UpdateUserRequest(Boolean enabled, Role role, String fullName) {}

    public record CategoryRequest(@NotBlank String name, String description) {}

    public record UpdateCategoryRequest(String name, String description, Boolean enabled) {}
}
