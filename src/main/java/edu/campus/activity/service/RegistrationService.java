package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.Activity;
import edu.campus.activity.model.ActivityStatus;
import edu.campus.activity.model.Registration;
import edu.campus.activity.model.RegistrationStatus;
import edu.campus.activity.repository.ActivityRepository;
import edu.campus.activity.repository.RegistrationRepository;
import edu.campus.activity.security.AuthenticatedUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

@Service
public class RegistrationService {

    private final ActivityRepository activityRepository;
    private final RegistrationRepository registrationRepository;
    private final GeofenceService geofenceService;
    private final RateLimiterService rateLimiterService;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;

    public RegistrationService(ActivityRepository activityRepository,
                               RegistrationRepository registrationRepository,
                               GeofenceService geofenceService,
                               RateLimiterService rateLimiterService,
                               AuditLogService auditLogService,
                               TransactionTemplate transactionTemplate) {
        this.activityRepository = activityRepository;
        this.registrationRepository = registrationRepository;
        this.geofenceService = geofenceService;
        this.rateLimiterService = rateLimiterService;
        this.auditLogService = auditLogService;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * V2 Safe Registration:
     * 1) Validates time window & status
     * 2) Atomic conditional SQL UPDATE (registered_count < max_capacity) prevents overselling under high concurrency
     * 3) Database UNIQUE(activity_id, student_id) constraint guarantees zero duplicate registrations
     */
    @Transactional
    public Registration registerSafe(Long activityId, AuthenticatedUser student) {
        Activity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));

        if (activity.getStatus() != ActivityStatus.APPROVED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACTIVITY_NOT_OPEN", "当前活动未审核通过或已下架，无法报名");
        }

        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(activity.getRegStartTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "REG_NOT_STARTED", "报名尚未开始");
        }
        if (now.isAfter(activity.getRegEndTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "REG_ENDED", "报名已截止");
        }

        Optional<Registration> existingOpt = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId());
        if (existingOpt.isPresent() && existingOpt.get().getStatus() == RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "您已报名该活动，请勿重复报名");
        }

        int updated = activityRepository.incrementRegisteredCountIfAvailable(activityId, now);
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "CAPACITY_FULL", "活动报名人数已达上限");
        }

        try {
            Registration reg;
            if (existingOpt.isPresent()) {
                reg = existingOpt.get();
                reg.setStatus(RegistrationStatus.REGISTERED);
                reg.setRegisteredAt(now);
                reg.setCancelledAt(null);
            } else {
                reg = new Registration();
                reg.setActivityId(activityId);
                reg.setStudentId(student.userId());
                reg.setStatus(RegistrationStatus.REGISTERED);
                reg.setRegisteredAt(now);
            }
            return registrationRepository.saveAndFlush(reg);
        } catch (DataIntegrityViolationException ex) {
            // Transaction rollback automatically reverts the atomic seat increment above.
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "并发重复报名已被唯一约束拦截");
        }
    }

    /**
     * V1 Unsafe Registration (Lab Baseline ONLY):
     * Intentionally demonstrates classic Check-Then-Act race condition without atomic seat lock.
     * Under concurrent requests, multiple threads pass the count check simultaneously and oversell capacity.
     */
    public Registration registerUnsafeBaseline(Long activityId, AuthenticatedUser student) {
        Activity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));
        if (activity.getStatus() != ActivityStatus.APPROVED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACTIVITY_NOT_OPEN", "当前活动不可报名");
        }

        long currentCount = registrationRepository.countByActivityIdAndStatus(activityId, RegistrationStatus.REGISTERED);
        if (currentCount >= activity.getMaxCapacity()) {
            throw new ApiException(HttpStatus.CONFLICT, "CAPACITY_FULL", "活动名额已满 (V1 Check)");
        }

        // Simulate typical business/network latency between SELECT and INSERT
        try {
            Thread.sleep(40);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        Optional<Registration> existingOpt = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId());
        if (existingOpt.isPresent() && existingOpt.get().getStatus() == RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "重复报名");
        }

        Registration reg = existingOpt.orElseGet(Registration::new);
        reg.setActivityId(activityId);
        reg.setStudentId(student.userId());
        reg.setStatus(RegistrationStatus.REGISTERED);
        reg.setRegisteredAt(LocalDateTime.now());
        reg.setCancelledAt(null);
        Registration saved = registrationRepository.saveAndFlush(reg);

        long afterCount = registrationRepository.countByActivityIdAndStatus(activityId, RegistrationStatus.REGISTERED);
        transactionTemplate.executeWithoutResult(status ->
                activityRepository.updateRegisteredCountDirect(activityId, (int) afterCount, LocalDateTime.now())
        );
        return saved;
    }

    @Transactional
    public void cancelRegistration(Long activityId, AuthenticatedUser student) {
        Activity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));

        LocalDateTime now = LocalDateTime.now();
        if (now.isAfter(activity.getRegEndTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CANCEL_WINDOW_CLOSED", "报名已截止，无法取消报名");
        }

        Registration reg = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_REGISTERED", "未找到您的报名记录"));
        if (reg.getStatus() != RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ALREADY_CANCELLED", "该报名已取消");
        }
        if (reg.isCheckedIn()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ALREADY_CHECKED_IN", "您已完成签到，无法取消报名");
        }

        int cancelled = registrationRepository.cancelActiveRegistration(activityId, student.userId(), now);
        if (cancelled == 1) {
            activityRepository.decrementRegisteredCount(activityId, now);
        }
    }

    /**
     * Production Check-in with Backend Geofence + TTL Code + Rate Limiting + Atomic Idempotency.
     */
    @Transactional
    public Map<String, Object> checkIn(Long activityId, AuthenticatedUser student,
                                       String code, Double lat, Double lng, boolean enforceGeofence) {
        String rateKey = "checkin:" + activityId + ":" + student.userId();
        if (!rateLimiterService.allowCheckinAttempt(rateKey)) {
            auditLogService.record("CHECKIN_RATE_LIMIT", "HIGH", student.username(), student.role().name(),
                    student.clientIp(), "POST /api/activities/" + activityId + "/checkin",
                    "触发签到频率限制（疑似暴力枚举签到码），1分钟内超过 " + rateLimiterService.getMaxCheckinAttemptsPerMinute() + " 次");
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "签到尝试过于频繁，请稍后再试（已触发防爆破限流）");
        }

        Activity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));

        if (activity.getStatus() != ActivityStatus.APPROVED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACTIVITY_NOT_APPROVED", "活动状态异常，无法签到");
        }

        Registration reg = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId())
                .orElseThrow(() -> {
                    auditLogService.record("CHECKIN_NO_REGISTRATION", "WARN", student.username(), student.role().name(),
                            student.clientIp(), "POST /api/activities/" + activityId + "/checkin",
                            "未报名学生尝试签到");
                    return new ApiException(HttpStatus.FORBIDDEN, "NOT_REGISTERED", "您未报名该活动，无签到资格");
                });

        if (reg.getStatus() != RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTRATION_CANCELLED", "您的报名已取消，无签到资格");
        }

        if (reg.isCheckedIn()) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_CHECKIN", "您已完成签到，请勿重复签到");
        }

        LocalDateTime now = LocalDateTime.now();
        if (!activity.isCheckinOpen() || activity.getCheckinCode() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CHECKIN_CLOSED", "组织者尚未开启现场签到");
        }
        if (activity.getCheckinCodeExpiresAt() != null && now.isAfter(activity.getCheckinCodeExpiresAt())) {
            auditLogService.record("CHECKIN_CODE_EXPIRED", "WARN", student.username(), student.role().name(),
                    student.clientIp(), "POST /api/activities/" + activityId + "/checkin",
                    "使用已过期签到码尝试签到");
            throw new ApiException(HttpStatus.BAD_REQUEST, "CODE_EXPIRED", "签到码已过期，请联系现场组织者获取最新签到码");
        }
        if (code == null || !activity.getCheckinCode().equalsIgnoreCase(code.trim())) {
            auditLogService.record("CHECKIN_INVALID_CODE", "WARN", student.username(), student.role().name(),
                    student.clientIp(), "POST /api/activities/" + activityId + "/checkin",
                    "输入错误签到码: " + code);
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CODE", "签到码不正确");
        }

        if (lat == null || lng == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MISSING_LOCATION", "缺少定位坐标，无法完成电子围栏校验");
        }

        double distance = geofenceService.calculateDistanceMeters(lat, lng, activity.getFenceLat(), activity.getFenceLng());
        if (enforceGeofence && distance > activity.getFenceRadiusMeters()) {
            auditLogService.record("GEOFENCE_VIOLATION", "HIGH", student.username(), student.role().name(),
                    student.clientIp(), "POST /api/activities/" + activityId + "/checkin",
                    String.format("电子围栏越界拦截：距离活动中心 %.2f 米，允许半径 %.2f 米 (提交坐标 %.6f, %.6f)",
                            distance, activity.getFenceRadiusMeters(), lat, lng));
            throw new ApiException(HttpStatus.FORBIDDEN, "OUT_OF_GEOFENCE",
                    String.format("电子围栏校验失败：您距离活动地点 %.1f 米，超出允许范围 %.0f 米", distance, activity.getFenceRadiusMeters()));
        }

        int updated = registrationRepository.markCheckedInAtomically(activityId, student.userId(), now, lat, lng, distance);
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_CHECKIN", "您已完成签到，请勿重复签到");
        }

        auditLogService.record("CHECKIN_SUCCESS", "INFO", student.username(), student.role().name(),
                student.clientIp(), "POST /api/activities/" + activityId + "/checkin",
                String.format("签到成功 (distance=%.2fm, geofenceEnforced=%s)", distance, enforceGeofence));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("activityId", activityId);
        result.put("checkedIn", true);
        result.put("checkinTime", now.toString());
        result.put("distanceMeters", distance);
        result.put("fenceRadiusMeters", activity.getFenceRadiusMeters());
        result.put("geofenceEnforced", enforceGeofence);
        return result;
    }
}
