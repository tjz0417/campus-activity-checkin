package edu.campus.activity.controller;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.*;
import edu.campus.activity.repository.*;
import edu.campus.activity.security.AuthHelper;
import edu.campus.activity.security.AuthenticatedUser;
import edu.campus.activity.service.AuditLogService;
import edu.campus.activity.service.RateLimiterService;
import edu.campus.activity.service.RegistrationService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verification Lab Controller:
 * Provides controlled V1 (unsafe baseline) vs V2 (hardened) comparison endpoints
 * to reproduce overselling / geofence bypass failures and verify fixes.
 */
@RestController
@RequestMapping("/api/lab")
public class LabExperimentController {

    private final boolean labEnabled;
    private final ActivityRepository activityRepository;
    private final ActivityCategoryRepository categoryRepository;
    private final RegistrationRepository registrationRepository;
    private final UserRepository userRepository;
    private final RegistrationService registrationService;
    private final RateLimiterService rateLimiterService;
    private final AuditLogService auditLogService;
    private final AuthHelper authHelper;
    private final TransactionTemplate transactionTemplate;

    public LabExperimentController(@Value("${app.lab.enabled:true}") boolean labEnabled,
                                   ActivityRepository activityRepository,
                                   ActivityCategoryRepository categoryRepository,
                                   RegistrationRepository registrationRepository,
                                   UserRepository userRepository,
                                   RegistrationService registrationService,
                                   RateLimiterService rateLimiterService,
                                   AuditLogService auditLogService,
                                   AuthHelper authHelper,
                                   TransactionTemplate transactionTemplate) {
        this.labEnabled = labEnabled;
        this.activityRepository = activityRepository;
        this.categoryRepository = categoryRepository;
        this.registrationRepository = registrationRepository;
        this.userRepository = userRepository;
        this.registrationService = registrationService;
        this.rateLimiterService = rateLimiterService;
        this.auditLogService = auditLogService;
        this.authHelper = authHelper;
        this.transactionTemplate = transactionTemplate;
    }

    private void ensureLabEnabled() {
        if (!labEnabled) {
            throw new ApiException(HttpStatus.NOT_FOUND, "LAB_DISABLED", "实验模式未开启");
        }
    }

    @PostMapping("/setup-concurrency-activity")
    @Transactional
    public Map<String, Object> setupConcurrencyActivity(@RequestBody(required = false) SetupRequest req,
                                                        HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser user = authHelper.requireRole(request, Role.ADMIN, Role.ORGANIZER);
        int capacity = (req != null && req.capacity() != null) ? Math.max(1, Math.min(req.capacity(), 50)) : 10;
        String title = (req != null && req.title() != null && !req.title().isBlank())
                ? req.title().trim()
                : "[并发验证实验] 热门讲座限量抢票测试";

        ActivityCategory cat = categoryRepository.findAllByOrderByIdAsc().stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "NO_CATEGORY", "缺少活动分类"));

        LocalDateTime now = LocalDateTime.now();
        Activity act = new Activity();
        act.setTitle(title);
        act.setCategoryId(cat.getId());
        act.setOrganizerId(user.userId());
        act.setDescription("用于演示 V1 无锁并发超卖（验证失败）与 V2 原子条件更新防超卖（验证成功）的专用实验活动。");
        act.setLocationName("软件工程实验室 A101");
        act.setFenceLat(31.230400);
        act.setFenceLng(121.473700);
        act.setFenceRadiusMeters(100.0);
        act.setRegStartTime(now.minusHours(1));
        act.setRegEndTime(now.plusDays(1));
        act.setEventStartTime(now.minusMinutes(10));
        act.setEventEndTime(now.plusHours(3));
        act.setMaxCapacity(capacity);
        act.setRegisteredCount(0);
        act.setStatus(ActivityStatus.APPROVED);
        act.setReviewRemark("自动化验证实验自动审批");
        act.setCheckinOpen(true);
        act.setCheckinCode("LAB888");
        act.setCheckinCodeExpiresAt(now.plusHours(2));
        act = activityRepository.save(act);

        return Map.of(
                "success", true,
                "activityId", act.getId(),
                "maxCapacity", act.getMaxCapacity(),
                "checkinCode", act.getCheckinCode(),
                "fenceLat", act.getFenceLat(),
                "fenceLng", act.getFenceLng(),
                "fenceRadiusMeters", act.getFenceRadiusMeters()
        );
    }

    @PostMapping("/register-unsafe/{activityId}")
    public Map<String, Object> registerUnsafe(@PathVariable Long activityId, HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Registration reg = registrationService.registerUnsafeBaseline(activityId, student);
        return Map.of("success", true, "mode", "V1_UNSAFE", "data", reg);
    }

    @PostMapping("/checkin-unsafe/{activityId}")
    public Map<String, Object> checkInUnsafe(@PathVariable Long activityId,
                                             @RequestBody ActivityController.CheckInRequest req,
                                             HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Map<String, Object> res = registrationService.checkIn(activityId, student, req.code(), req.lat(), req.lng(), false);
        return Map.of("success", true, "mode", "V1_NO_BACKEND_GEOFENCE", "data", res);
    }

    @PostMapping("/expire-checkin/{activityId}")
    @Transactional
    public Map<String, Object> forceExpireCheckIn(@PathVariable Long activityId, HttpServletRequest request) {
        ensureLabEnabled();
        authHelper.requireRole(request, Role.ADMIN, Role.ORGANIZER);
        Activity a = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));
        a.setCheckinOpen(true);
        a.setCheckinCodeExpiresAt(LocalDateTime.now().minusMinutes(5));
        activityRepository.save(a);
        return Map.of("success", true, "message", "已将该活动签到码置为过期状态用于实验验证");
    }

    @PostMapping("/reset-rate-limit/{activityId}/{studentId}")
    public Map<String, Object> resetRateLimit(@PathVariable Long activityId,
                                              @PathVariable Long studentId,
                                              HttpServletRequest request) {
        ensureLabEnabled();
        authHelper.requireRole(request, Role.ADMIN, Role.ORGANIZER);
        rateLimiterService.clear("checkin:" + activityId + ":" + studentId);
        return Map.of("success", true);
    }

    /**
     * One-click built-in Concurrency Fail -> Pass Experiment Runner for Live Demo / UI Lab.
     */
    @PostMapping("/run-concurrency-demo")
    public Map<String, Object> runConcurrencyDemo(@RequestBody(required = false) ConcurrencyDemoRequest req,
                                                  HttpServletRequest request) throws Exception {
        ensureLabEnabled();
        AuthenticatedUser operator = authHelper.requireRole(request, Role.ADMIN, Role.ORGANIZER);
        int capacity = (req != null && req.capacity() != null) ? Math.max(2, Math.min(req.capacity(), 25)) : 10;
        int concurrency = (req != null && req.concurrency() != null) ? Math.max(capacity + 5, Math.min(req.concurrency(), 50)) : 40;

        List<User> loadStudents = userRepository.findByRoleOrderByIdAsc(Role.STUDENT).stream()
                .filter(u -> u.getUsername().startsWith("load"))
                .limit(concurrency)
                .toList();
        if (loadStudents.size() < capacity) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INSUFFICIENT_LOAD_USERS", "压测学生账号数量不足");
        }

        Activity v1Act = createTempLabActivity(operator.userId(), "[实验对照] V1 无锁并发抢票", capacity);
        Map<String, Object> v1Result = executeBatchRegistration(v1Act.getId(), capacity, loadStudents, false);

        Activity v2Act = createTempLabActivity(operator.userId(), "[实验对照] V2 原子条件更新防超卖", capacity);
        Map<String, Object> v2Result = executeBatchRegistration(v2Act.getId(), capacity, loadStudents, true);

        auditLogService.record("LAB_CONCURRENCY_EXPERIMENT", "INFO", operator.username(), operator.role().name(),
                operator.clientIp(), "POST /api/lab/run-concurrency-demo",
                String.format("并发抢票对照实验完成 (名额=%d, 并发=%d): V1实际报名=%s(超卖=%s), V2实际报名=%s(超卖=%s)",
                        capacity, loadStudents.size(),
                        v1Result.get("actualDbRegistered"), v1Result.get("oversoldCount"),
                        v2Result.get("actualDbRegistered"), v2Result.get("oversoldCount")));

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("success", true);
        report.put("capacity", capacity);
        report.put("concurrency", loadStudents.size());
        report.put("v1Unsafe", v1Result);
        report.put("v2Safe", v2Result);
        return report;
    }

    private Activity createTempLabActivity(Long organizerId, String title, int capacity) {
        ActivityCategory cat = categoryRepository.findAllByOrderByIdAsc().getFirst();
        LocalDateTime now = LocalDateTime.now();
        Activity act = new Activity();
        act.setTitle(title);
        act.setCategoryId(cat.getId());
        act.setOrganizerId(organizerId);
        act.setDescription("并发完整性自动化对照实验活动");
        act.setLocationName("实验中心机房");
        act.setFenceLat(31.2304);
        act.setFenceLng(121.4737);
        act.setFenceRadiusMeters(100.0);
        act.setRegStartTime(now.minusHours(1));
        act.setRegEndTime(now.plusHours(2));
        act.setEventStartTime(now.plusHours(3));
        act.setEventEndTime(now.plusHours(5));
        act.setMaxCapacity(capacity);
        act.setRegisteredCount(0);
        act.setStatus(ActivityStatus.APPROVED);
        return activityRepository.save(act);
    }

    private Map<String, Object> executeBatchRegistration(Long activityId, int capacity,
                                                         List<User> students, boolean safeMode) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(students.size());
        CountDownLatch ready = new CountDownLatch(students.size());
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger rejectedCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();

        long t0 = System.currentTimeMillis();
        for (User stu : students) {
            futures.add(pool.submit(() -> {
                AuthenticatedUser au = new AuthenticatedUser(stu.getId(), stu.getUsername(), stu.getFullName(), Role.STUDENT, "127.0.0.1");
                ready.countDown();
                try {
                    start.await();
                    if (safeMode) {
                        registrationService.registerSafe(activityId, au);
                    } else {
                        registrationService.registerUnsafeBaseline(activityId, au);
                    }
                    successCount.incrementAndGet();
                } catch (Exception e) {
                    rejectedCount.incrementAndGet();
                }
            }));
        }
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        long elapsedMs = System.currentTimeMillis() - t0;
        pool.shutdown();

        long dbRegistered = registrationRepository.countByActivityIdAndStatus(activityId, RegistrationStatus.REGISTERED);
        Activity refreshed = activityRepository.findById(activityId).orElseThrow();
        long oversold = Math.max(0, dbRegistered - capacity);

        // Clean up temp activity registrations so main UI stays clean
        cleanupTempActivity(activityId);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("mode", safeMode ? "V2_SAFE_ATOMIC" : "V1_UNSAFE_CHECK_THEN_ACT");
        res.put("expectedMaxCapacity", capacity);
        res.put("successResponses", successCount.get());
        res.put("rejectedResponses", rejectedCount.get());
        res.put("actualDbRegistered", dbRegistered);
        res.put("activityCounterValue", refreshed.getRegisteredCount());
        res.put("oversoldCount", oversold);
        res.put("passed", dbRegistered == capacity && oversold == 0);
        res.put("elapsedMs", elapsedMs);
        return res;
    }

    private void cleanupTempActivity(Long activityId) {
        transactionTemplate.executeWithoutResult(status -> {
            registrationRepository.deleteByActivityId(activityId);
            activityRepository.deleteById(activityId);
        });
    }

    public record SetupRequest(Integer capacity, String title) {}
    public record ConcurrencyDemoRequest(Integer capacity, Integer concurrency) {}
}
