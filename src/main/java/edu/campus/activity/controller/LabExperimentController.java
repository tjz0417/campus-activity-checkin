package edu.campus.activity.controller;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.*;
import edu.campus.activity.repository.*;
import edu.campus.activity.security.AuthHelper;
import edu.campus.activity.security.AuthenticatedUser;
import edu.campus.activity.service.*;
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
 * Verification Lab Controller (v2.0):
 * Supports 3-tier concurrency experiments (V1 Unsafe -> V2 DB Atomic -> V3 Lock-Free Pre-Deduction),
 * Circle & Polygon geofence bypass/enforcement tests, Dynamic TOTP, Anti-Proxy, and Anti-Replay verification.
 */
@RestController
@RequestMapping("/api/lab")
public class LabExperimentController {

    private final boolean labEnabled;
    private final ActivityRepository activityRepository;
    private final ActivityCategoryRepository categoryRepository;
    private final RegistrationRepository registrationRepository;
    private final WaitlistRepository waitlistRepository;
    private final UserRepository userRepository;
    private final RegistrationService registrationService;
    private final TotpCheckinService totpCheckinService;
    private final RateLimiterService rateLimiterService;
    private final LoginProtectionService loginProtectionService;
    private final SeatCacheService seatCacheService;
    private final AuditLogService auditLogService;
    private final AuthHelper authHelper;
    private final TransactionTemplate transactionTemplate;

    public LabExperimentController(@Value("${app.lab.enabled:true}") boolean labEnabled,
                                   ActivityRepository activityRepository,
                                   ActivityCategoryRepository categoryRepository,
                                   RegistrationRepository registrationRepository,
                                   WaitlistRepository waitlistRepository,
                                   UserRepository userRepository,
                                   RegistrationService registrationService,
                                   TotpCheckinService totpCheckinService,
                                   RateLimiterService rateLimiterService,
                                   LoginProtectionService loginProtectionService,
                                   SeatCacheService seatCacheService,
                                   AuditLogService auditLogService,
                                   AuthHelper authHelper,
                                   TransactionTemplate transactionTemplate) {
        this.labEnabled = labEnabled;
        this.activityRepository = activityRepository;
        this.categoryRepository = categoryRepository;
        this.registrationRepository = registrationRepository;
        this.waitlistRepository = waitlistRepository;
        this.userRepository = userRepository;
        this.registrationService = registrationService;
        this.totpCheckinService = totpCheckinService;
        this.rateLimiterService = rateLimiterService;
        this.loginProtectionService = loginProtectionService;
        this.seatCacheService = seatCacheService;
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
        int capacity = (req != null && req.capacity() != null) ? Math.max(1, Math.min(req.capacity(), 100)) : 10;
        String title = (req != null && req.title() != null && !req.title().isBlank())
                ? req.title().trim()
                : "[并发验证实验] 热门讲座限量抢票测试";
        boolean polygon = req != null && "POLYGON".equalsIgnoreCase(req.fenceType());
        boolean dynamicMode = req != null && Boolean.TRUE.equals(req.dynamicMode());

        ActivityCategory cat = categoryRepository.findAllByOrderByIdAsc().stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "NO_CATEGORY", "缺少活动分类"));

        LocalDateTime now = LocalDateTime.now();
        Activity act = new Activity();
        act.setTitle(title);
        act.setCategoryId(cat.getId());
        act.setOrganizerId(user.userId());
        act.setDescription("自动化实验验证专用活动");
        act.setLocationName(polygon ? "东区标准田径场（多边形围栏）" : "软件工程实验室 A101");
        act.setFenceType(polygon ? GeofenceType.POLYGON : GeofenceType.CIRCLE);
        act.setFenceLat(polygon ? 31.233000 : 31.230400);
        act.setFenceLng(polygon ? 121.476500 : 121.473700);
        act.setFenceRadiusMeters(100.0);
        if (polygon) {
            act.setFencePolygonJson("[{\"lat\":31.2323,\"lng\":121.4754},{\"lat\":31.2323,\"lng\":121.4776},{\"lat\":31.2337,\"lng\":121.4776},{\"lat\":31.2337,\"lng\":121.4754}]");
        }
        act.setRegStartTime(now.minusHours(1));
        act.setRegEndTime(now.plusDays(1));
        act.setEventStartTime(now.minusMinutes(10));
        act.setEventEndTime(now.plusHours(3));
        act.setMaxCapacity(capacity);
        act.setRegisteredCount(0);
        act.setStatus(ActivityStatus.APPROVED);
        act.setReviewRemark("自动化验证实验自动审批");
        act.setCheckinOpen(true);
        act.setDynamicCheckinEnabled(dynamicMode);
        String secret = totpCheckinService.generateSecret();
        act.setCheckinSecret(secret);
        String code = dynamicMode ? totpCheckinService.currentCode(secret) : "LAB888";
        act.setCheckinCode(code);
        act.setCheckinCodeExpiresAt(now.plusHours(2));
        act = activityRepository.save(act);

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("success", true);
        res.put("activityId", act.getId());
        res.put("maxCapacity", act.getMaxCapacity());
        res.put("checkinCode", code);
        res.put("expiredTotpCode", totpCheckinService.codeForStep(secret, totpCheckinService.currentStep() - 5));
        res.put("fenceType", act.getFenceType().name());
        res.put("fenceLat", act.getFenceLat());
        res.put("fenceLng", act.getFenceLng());
        res.put("fenceRadiusMeters", act.getFenceRadiusMeters());
        return res;
    }

    @PostMapping("/register-unsafe/{activityId}")
    public Map<String, Object> registerUnsafe(@PathVariable Long activityId, HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Registration reg = registrationService.registerUnsafeBaseline(activityId, student);
        return Map.of("success", true, "mode", "V1_UNSAFE", "data", reg);
    }

    @PostMapping("/register-v2/{activityId}")
    public Map<String, Object> registerV2(@PathVariable Long activityId, HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Registration reg = registrationService.registerSafe(activityId, student);
        return Map.of("success", true, "mode", "V2_DB_ATOMIC", "data", reg);
    }

    @PostMapping("/register-v3/{activityId}")
    public Map<String, Object> registerV3(@PathVariable Long activityId, HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Registration reg = registrationService.registerFastV3(activityId, student);
        return Map.of("success", true, "mode", "V3_ATOMIC_PRE_DEDUCT", "data", reg);
    }

    @PostMapping("/checkin-unsafe/{activityId}")
    public Map<String, Object> checkInUnsafe(@PathVariable Long activityId,
                                             @RequestBody ActivityController.CheckInRequest req,
                                             HttpServletRequest request) {
        ensureLabEnabled();
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Map<String, Object> res = registrationService.checkIn(
                activityId, student, req.code(), req.lat(), req.lng(),
                req.deviceId(), null, null, false, false);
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
        return Map.of("success", true, "message", "已将该活动签到码置为过期状态");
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

    @PostMapping("/unlock-login/{username}")
    public Map<String, Object> unlockLogin(@PathVariable String username, HttpServletRequest request) {
        ensureLabEnabled();
        authHelper.requireRole(request, Role.ADMIN, Role.ORGANIZER);
        loginProtectionService.clear(username);
        return Map.of("success", true);
    }

    /**
     * One-click 3-Tier Concurrency Comparison (V1 Unsafe -> V2 DB Atomic -> V3 Atomic Pre-Deduct)
     * with QPS, Average Latency, P95 Latency, and Overselling metrics.
     */
    @PostMapping("/run-concurrency-demo")
    public Map<String, Object> runConcurrencyDemo(@RequestBody(required = false) ConcurrencyDemoRequest req,
                                                  HttpServletRequest request) throws Exception {
        ensureLabEnabled();
        AuthenticatedUser operator = authHelper.requireRole(request, Role.ADMIN, Role.ORGANIZER);
        int capacity = (req != null && req.capacity() != null) ? Math.max(2, Math.min(req.capacity(), 40)) : 10;
        int concurrency = (req != null && req.concurrency() != null) ? Math.max(capacity + 10, Math.min(req.concurrency(), 120)) : 60;

        List<User> loadStudents = userRepository.findByRoleOrderByIdAsc(Role.STUDENT).stream()
                .filter(u -> u.getUsername().startsWith("load"))
                .limit(concurrency)
                .toList();
        if (loadStudents.size() < capacity) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INSUFFICIENT_LOAD_USERS", "压测学生账号数量不足");
        }

        Activity v1Act = createTempLabActivity(operator.userId(), "[实验对照] V1 无锁并发抢票", capacity);
        Map<String, Object> v1Result = executeBatchRegistration(v1Act.getId(), capacity, loadStudents, 1);

        Activity v2Act = createTempLabActivity(operator.userId(), "[实验对照] V2 数据库原子条件更新", capacity);
        Map<String, Object> v2Result = executeBatchRegistration(v2Act.getId(), capacity, loadStudents, 2);

        Activity v3Act = createTempLabActivity(operator.userId(), "[实验对照] V3 内存原子预扣+DB落库", capacity);
        Map<String, Object> v3Result = executeBatchRegistration(v3Act.getId(), capacity, loadStudents, 3);

        auditLogService.record("LAB_CONCURRENCY_3TIER", "INFO", operator.username(), operator.role().name(),
                operator.clientIp(), "POST /api/lab/run-concurrency-demo",
                String.format("三级并发对照实验完成(名额=%d,并发=%d): V1超卖=%s, V2超卖=%s(QPS=%s), V3超卖=%s(QPS=%s)",
                        capacity, loadStudents.size(),
                        v1Result.get("oversoldCount"),
                        v2Result.get("oversoldCount"), v2Result.get("qps"),
                        v3Result.get("oversoldCount"), v3Result.get("qps")));

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("success", true);
        report.put("capacity", capacity);
        report.put("concurrency", loadStudents.size());
        report.put("v1Unsafe", v1Result);
        report.put("v2Safe", v2Result);
        report.put("v3Fast", v3Result);
        return report;
    }

    private Activity createTempLabActivity(Long organizerId, String title, int capacity) {
        ActivityCategory cat = categoryRepository.findAllByOrderByIdAsc().getFirst();
        LocalDateTime now = LocalDateTime.now();
        Activity act = new Activity();
        act.setTitle(title);
        act.setCategoryId(cat.getId());
        act.setOrganizerId(organizerId);
        act.setDescription("并发完整性自动化三级对照实验活动");
        act.setLocationName("实验中心机房");
        act.setFenceType(GeofenceType.CIRCLE);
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
                                                         List<User> students, int tier) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(students.size());
        CountDownLatch ready = new CountDownLatch(students.size());
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger rejectedCount = new AtomicInteger();
        ConcurrentLinkedQueue<Double> latenciesMs = new ConcurrentLinkedQueue<>();
        List<Future<?>> futures = new ArrayList<>();

        long t0 = System.nanoTime();
        for (User stu : students) {
            futures.add(pool.submit(() -> {
                AuthenticatedUser au = new AuthenticatedUser(stu.getId(), stu.getUsername(), stu.getFullName(), Role.STUDENT, "127.0.0.1");
                ready.countDown();
                try {
                    start.await();
                    long reqStart = System.nanoTime();
                    try {
                        if (tier == 1) {
                            registrationService.registerUnsafeBaseline(activityId, au);
                        } else if (tier == 2) {
                            registrationService.registerSafe(activityId, au);
                        } else {
                            registrationService.registerFastV3(activityId, au);
                        }
                        successCount.incrementAndGet();
                    } catch (Exception e) {
                        rejectedCount.incrementAndGet();
                    } finally {
                        latenciesMs.add((System.nanoTime() - reqStart) / 1_000_000.0);
                    }
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        for (Future<?> f : futures) {
            f.get(20, TimeUnit.SECONDS);
        }
        double elapsedMs = Math.max(0.5, (System.nanoTime() - t0) / 1_000_000.0);
        pool.shutdown();

        List<Double> sortedLat = new ArrayList<>(latenciesMs);
        Collections.sort(sortedLat);
        double avgLat = sortedLat.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double p95Lat = sortedLat.isEmpty() ? 0.0 : sortedLat.get((int) Math.min(sortedLat.size() - 1, Math.floor(sortedLat.size() * 0.95)));
        double qps = (students.size() * 1000.0) / elapsedMs;

        long dbRegistered = registrationRepository.countByActivityIdAndStatus(activityId, RegistrationStatus.REGISTERED);
        Activity refreshed = activityRepository.findById(activityId).orElseThrow();
        long oversold = Math.max(0, dbRegistered - capacity);

        cleanupTempActivity(activityId);

        String modeLabel = switch (tier) {
            case 1 -> "V1_UNSAFE_CHECK_THEN_ACT";
            case 2 -> "V2_DB_ATOMIC_SQL";
            default -> "V3_ATOMIC_PRE_DEDUCT";
        };

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("mode", modeLabel);
        res.put("expectedMaxCapacity", capacity);
        res.put("successResponses", successCount.get());
        res.put("rejectedResponses", rejectedCount.get());
        res.put("actualDbRegistered", dbRegistered);
        res.put("activityCounterValue", refreshed.getRegisteredCount());
        res.put("oversoldCount", oversold);
        res.put("passed", dbRegistered == capacity && oversold == 0);
        res.put("elapsedMs", Math.round(elapsedMs * 10.0) / 10.0);
        res.put("avgLatencyMs", Math.round(avgLat * 100.0) / 100.0);
        res.put("p95LatencyMs", Math.round(p95Lat * 100.0) / 100.0);
        res.put("qps", Math.round(qps * 10.0) / 10.0);
        return res;
    }

    private void cleanupTempActivity(Long activityId) {
        seatCacheService.invalidate(activityId);
        transactionTemplate.executeWithoutResult(status -> {
            waitlistRepository.deleteByActivityId(activityId);
            registrationRepository.deleteByActivityId(activityId);
            activityRepository.deleteById(activityId);
        });
    }

    public record SetupRequest(Integer capacity, String title, String fenceType, Boolean dynamicMode) {}
    public record ConcurrencyDemoRequest(Integer capacity, Integer concurrency) {}
}
