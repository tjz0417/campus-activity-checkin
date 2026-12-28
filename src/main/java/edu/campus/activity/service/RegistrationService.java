package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.*;
import edu.campus.activity.repository.*;
import edu.campus.activity.security.AuthenticatedUser;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class RegistrationService {

    private final ActivityRepository activityRepository;
    private final RegistrationRepository registrationRepository;
    private final WaitlistRepository waitlistRepository;
    private final ActivityNoticeRepository noticeRepository;
    private final UserRepository userRepository;
    private final GeofenceService geofenceService;
    private final TotpCheckinService totpCheckinService;
    private final RateLimiterService rateLimiterService;
    private final ReplayProtectionService replayProtectionService;
    private final SeatCacheService seatCacheService;
    private final AuditLogService auditLogService;
    private final TransactionTemplate transactionTemplate;
    private final int maxCheckinsPerDevice;

    public RegistrationService(ActivityRepository activityRepository,
                               RegistrationRepository registrationRepository,
                               WaitlistRepository waitlistRepository,
                               ActivityNoticeRepository noticeRepository,
                               UserRepository userRepository,
                               GeofenceService geofenceService,
                               TotpCheckinService totpCheckinService,
                               RateLimiterService rateLimiterService,
                               ReplayProtectionService replayProtectionService,
                               SeatCacheService seatCacheService,
                               AuditLogService auditLogService,
                               TransactionTemplate transactionTemplate,
                               @Value("${app.security.max-checkins-per-device:2}") int maxCheckinsPerDevice) {
        this.activityRepository = activityRepository;
        this.registrationRepository = registrationRepository;
        this.waitlistRepository = waitlistRepository;
        this.noticeRepository = noticeRepository;
        this.userRepository = userRepository;
        this.geofenceService = geofenceService;
        this.totpCheckinService = totpCheckinService;
        this.rateLimiterService = rateLimiterService;
        this.replayProtectionService = replayProtectionService;
        this.seatCacheService = seatCacheService;
        this.auditLogService = auditLogService;
        this.transactionTemplate = transactionTemplate;
        this.maxCheckinsPerDevice = Math.max(1, maxCheckinsPerDevice);
    }

    /**
     * V2 Safe Registration:
     * Single-statement atomic SQL conditional update + database unique constraint.
     */
    @Transactional
    public Registration registerSafe(Long activityId, AuthenticatedUser student) {
        Activity activity = validateRegistrationWindow(activityId);

        Optional<Registration> existingOpt = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId());
        if (existingOpt.isPresent() && existingOpt.get().getStatus() == RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "您已报名该活动，请勿重复报名");
        }

        LocalDateTime now = LocalDateTime.now();
        int updated = activityRepository.incrementRegisteredCountIfAvailable(activityId, now);
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "CAPACITY_FULL", "活动报名人数已达上限，可选择加入候补队列");
        }

        return persistRegistration(activityId, student.userId(), existingOpt, now);
    }

    /**
     * V3 High-Concurrency Registration (Lock-Free Atomic Pre-Deduction + DB Atomic Commit):
     * Excess traffic fast-fails in JVM memory in microseconds before acquiring DB row locks,
     * dramatically boosting QPS and reducing P95 latency while preserving 100% ACID consistency.
     */
    public Registration registerFastV3(Long activityId, AuthenticatedUser student) {
        Activity activity = validateRegistrationWindow(activityId);
        SeatCacheService.PreDeductOutcome pre = seatCacheService.tryPreDeduct(
                activityId, activity.getMaxCapacity(), activity.getRegisteredCount(), student.userId());
        if (pre == SeatCacheService.PreDeductOutcome.DUPLICATE) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "您已报名该活动，请勿重复报名 (V3 Fast-Reject)");
        }
        if (pre == SeatCacheService.PreDeductOutcome.SOLD_OUT) {
            throw new ApiException(HttpStatus.CONFLICT, "CAPACITY_FULL", "活动名额已满，可选择加入候补队列 (V3 Fast-Reject)");
        }

        try {
            return transactionTemplate.execute(status -> {
                LocalDateTime now = LocalDateTime.now();
                Optional<Registration> existingOpt = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId());
                if (existingOpt.isPresent() && existingOpt.get().getStatus() == RegistrationStatus.REGISTERED) {
                    throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "您已报名该活动，请勿重复报名");
                }
                int updated = activityRepository.incrementRegisteredCountIfAvailable(activityId, now);
                if (updated == 0) {
                    throw new ApiException(HttpStatus.CONFLICT, "CAPACITY_FULL", "活动报名人数已达上限");
                }
                return persistRegistration(activityId, student.userId(), existingOpt, now);
            });
        } catch (RuntimeException ex) {
            seatCacheService.rollbackPreDeduct(activityId, student.userId());
            throw ex;
        }
    }

    /**
     * V1 Unsafe Registration (Lab Baseline ONLY):
     * Demonstrates classic Check-Then-Act race condition without atomic seat lock.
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

        try {
            Thread.sleep(35);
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

    /**
     * Cancel registration & automatically promote the earliest student in FIFO waitlist if present.
     */
    @Transactional
    public Map<String, Object> cancelRegistration(Long activityId, AuthenticatedUser student) {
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
        Map<String, Object> outcome = new LinkedHashMap<>();
        outcome.put("cancelled", cancelled == 1);
        outcome.put("promotedStudentId", null);

        if (cancelled == 1) {
            List<WaitlistEntry> waiting = waitlistRepository.findByActivityIdAndStatusOrderByCreatedAtAsc(activityId, WaitlistStatus.WAITING);
            if (!waiting.isEmpty()) {
                WaitlistEntry next = waiting.getFirst();
                next.setStatus(WaitlistStatus.PROMOTED);
                next.setPromotedAt(now);
                waitlistRepository.save(next);

                Optional<Registration> nextRegOpt = registrationRepository.findByActivityIdAndStudentId(activityId, next.getStudentId());
                persistRegistration(activityId, next.getStudentId(), nextRegOpt, now);

                User promotedUser = userRepository.findById(next.getStudentId()).orElse(null);
                String promotedName = promotedUser != null ? promotedUser.getFullName() : ("学生#" + next.getStudentId());
                ActivityNotice notice = new ActivityNotice();
                notice.setActivityId(activityId);
                notice.setPublisherId(activity.getOrganizerId());
                notice.setTitle("候补队列自动递补成功通知");
                notice.setContent("因有同学取消报名，候补队列第一顺位同学【" + promotedName + "】已由系统自动递补报名成功！");
                notice.setCreatedAt(now);
                noticeRepository.save(notice);

                auditLogService.record("WAITLIST_AUTO_PROMOTED", "INFO", student.username(), student.role().name(),
                        student.clientIp(), "DELETE /api/activities/" + activityId + "/register",
                        "取消报名触发候补自动递补：学生 " + promotedName + " (id=" + next.getStudentId() + ") 获得活动 #" + activityId + " 名额");
                seatCacheService.invalidate(activityId);
                outcome.put("promotedStudentId", next.getStudentId());
                outcome.put("promotedStudentName", promotedName);
            } else {
                activityRepository.decrementRegisteredCount(activityId, now);
                seatCacheService.releaseSeat(activityId, student.userId());
            }
        }
        return outcome;
    }

    @Transactional
    public Map<String, Object> joinWaitlist(Long activityId, AuthenticatedUser student) {
        Activity activity = validateRegistrationWindow(activityId);
        Optional<Registration> existingReg = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId());
        if (existingReg.isPresent() && existingReg.get().getStatus() == RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_REGISTERED", "您已正式报名该活动，无需加入候补队列");
        }
        if (activity.getRegisteredCount() < activity.getMaxCapacity()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SEATS_AVAILABLE", "当前仍有空余名额，请直接点击报名");
        }

        Optional<WaitlistEntry> existingWl = waitlistRepository.findByActivityIdAndStudentId(activityId, student.userId());
        WaitlistEntry entry;
        if (existingWl.isPresent()) {
            entry = existingWl.get();
            if (entry.getStatus() == WaitlistStatus.WAITING) {
                throw new ApiException(HttpStatus.CONFLICT, "ALREADY_IN_WAITLIST", "您已在候补队列中");
            }
            entry.setStatus(WaitlistStatus.WAITING);
            entry.setCreatedAt(LocalDateTime.now());
            entry.setPromotedAt(null);
        } else {
            entry = new WaitlistEntry();
            entry.setActivityId(activityId);
            entry.setStudentId(student.userId());
            entry.setStatus(WaitlistStatus.WAITING);
            entry.setCreatedAt(LocalDateTime.now());
        }
        waitlistRepository.save(entry);

        List<WaitlistEntry> queue = waitlistRepository.findByActivityIdAndStatusOrderByCreatedAtAsc(activityId, WaitlistStatus.WAITING);
        int position = 1;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).getStudentId().equals(student.userId())) {
                position = i + 1;
                break;
            }
        }
        return Map.of("activityId", activityId, "status", "WAITING", "position", position, "queueSize", queue.size());
    }

    @Transactional
    public void leaveWaitlist(Long activityId, AuthenticatedUser student) {
        WaitlistEntry entry = waitlistRepository.findByActivityIdAndStudentId(activityId, student.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_IN_WAITLIST", "您未在该活动的候补队列中"));
        if (entry.getStatus() == WaitlistStatus.WAITING) {
            entry.setStatus(WaitlistStatus.CANCELLED);
            waitlistRepository.save(entry);
        }
    }

    /**
     * Hardened Check-in:
     * 1) Anti-Replay Protection (Timestamp + Nonce)
     * 2) Rate Limiting (Brute-force protection)
     * 3) Eligibility & Idempotency
     * 4) Dynamic 30s HMAC-TOTP OR Static TTL Check-in Code verification
     * 5) Electronic Geofence (CIRCLE Haversine OR POLYGON Ray-Casting)
     * 6) Anti-Proxy Risk Control (limits distinct students checked in on same device fingerprint)
     */
    @Transactional
    public Map<String, Object> checkIn(Long activityId, AuthenticatedUser student,
                                       String code, Double lat, Double lng,
                                       String deviceId, String nonce, String timestampHeader,
                                       boolean enforceGeofence, boolean enforceAntiProxy) {
        String resource = "POST /api/activities/" + activityId + "/checkin";
        replayProtectionService.validateIfPresent(nonce, timestampHeader, student, resource);

        String rateKey = "checkin:" + activityId + ":" + student.userId();
        if (!rateLimiterService.allowCheckinAttempt(rateKey)) {
            auditLogService.record("CHECKIN_RATE_LIMIT", "HIGH", student.username(), student.role().name(),
                    student.clientIp(), resource,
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
                            student.clientIp(), resource, "未报名学生尝试签到");
                    return new ApiException(HttpStatus.FORBIDDEN, "NOT_REGISTERED", "您未报名该活动，无签到资格");
                });

        if (reg.getStatus() != RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTRATION_CANCELLED", "您的报名已取消，无签到资格");
        }
        if (reg.isCheckedIn()) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_CHECKIN", "您已完成签到，请勿重复签到");
        }

        LocalDateTime now = LocalDateTime.now();
        if (!activity.isCheckinOpen()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CHECKIN_CLOSED", "组织者尚未开启现场签到");
        }
        if (activity.getCheckinCodeExpiresAt() != null && now.isAfter(activity.getCheckinCodeExpiresAt())) {
            auditLogService.record("CHECKIN_CODE_EXPIRED", "WARN", student.username(), student.role().name(),
                    student.clientIp(), resource, "使用已过期签到码尝试签到");
            throw new ApiException(HttpStatus.BAD_REQUEST, "CODE_EXPIRED", "签到已过截止时间，请联系现场组织者");
        }

        // Verify code: Dynamic TOTP mode vs Static code mode
        if (activity.isDynamicCheckinEnabled() && activity.getCheckinSecret() != null) {
            boolean validDynamic = totpCheckinService.verify(activity.getCheckinSecret(), code, true);
            if (!validDynamic) {
                auditLogService.record("CHECKIN_TOTP_INVALID", "HIGH", student.username(), student.role().name(),
                        student.clientIp(), resource, "动态 TOTP 签到码校验失败（疑似使用过期截图代签）: " + code);
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DYNAMIC_CODE", "动态签到码无效或已刷新过期（每 30 秒滚动更新）");
            }
        } else {
            if (activity.getCheckinCode() == null || code == null || !activity.getCheckinCode().equalsIgnoreCase(code.trim())) {
                auditLogService.record("CHECKIN_INVALID_CODE", "WARN", student.username(), student.role().name(),
                        student.clientIp(), resource, "输入错误签到码: " + code);
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CODE", "签到码不正确");
            }
        }

        if (lat == null || lng == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MISSING_LOCATION", "缺少定位坐标，无法完成电子围栏校验");
        }

        // Electronic Geofence Evaluation (CIRCLE or POLYGON)
        GeofenceService.GeofenceEvaluation eval = geofenceService.evaluateActivityFence(activity, lat, lng);
        if (enforceGeofence && !eval.inside()) {
            String msg = eval.fenceType() == GeofenceType.POLYGON
                    ? String.format("多边形电子围栏校验失败：当前位置不在活动划定多边形区域内（距中心 %.1f 米）", eval.distanceMeters())
                    : String.format("圆形电子围栏校验失败：您距离活动地点 %.1f 米，超出允许范围 %.0f 米", eval.distanceMeters(), activity.getFenceRadiusMeters());
            auditLogService.record("GEOFENCE_VIOLATION", "HIGH", student.username(), student.role().name(),
                    student.clientIp(), resource,
                    String.format("[%s] 越界拦截 (dist=%.2fm, coord=%.6f,%.6f)", eval.fenceType(), eval.distanceMeters(), lat, lng));
            throw new ApiException(HttpStatus.FORBIDDEN, "OUT_OF_GEOFENCE", msg);
        }

        // Anti-Proxy Device Fingerprint Risk Control
        String effectiveDeviceId = (deviceId != null && !deviceId.isBlank()) ? deviceId.trim() : ("ip:" + student.clientIp());
        if (enforceAntiProxy && deviceId != null && !deviceId.isBlank()) {
            long otherStudentsOnDevice = registrationRepository
                    .countByActivityIdAndCheckedInTrueAndCheckinDeviceIdAndStudentIdNot(activityId, effectiveDeviceId, student.userId());
            if (otherStudentsOnDevice >= maxCheckinsPerDevice) {
                auditLogService.record("PROXY_CHECKIN_SUSPECTED", "HIGH", student.username(), student.role().name(),
                        student.clientIp(), resource,
                        "同设备防代签风控拦截：设备 [" + effectiveDeviceId + "] 已为 " + otherStudentsOnDevice + " 名其他学生完成签到");
                throw new ApiException(HttpStatus.FORBIDDEN, "PROXY_CHECKIN_SUSPECTED",
                        "防代签风控拦截：同一设备不可连续为多名学生代签（上限 " + maxCheckinsPerDevice + " 人）");
            }
        }

        int updated = registrationRepository.markCheckedInAtomically(
                activityId, student.userId(), now, lat, lng, eval.distanceMeters(), effectiveDeviceId);
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_CHECKIN", "您已完成签到，请勿重复签到");
        }

        auditLogService.record("CHECKIN_SUCCESS", "INFO", student.username(), student.role().name(),
                student.clientIp(), resource,
                String.format("签到成功 (fence=%s, dynamic=%s, dist=%.2fm)", eval.fenceType(), activity.isDynamicCheckinEnabled(), eval.distanceMeters()));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("activityId", activityId);
        result.put("checkedIn", true);
        result.put("checkinTime", now.toString());
        result.put("distanceMeters", eval.distanceMeters());
        result.put("fenceType", eval.fenceType().name());
        result.put("fenceRadiusMeters", activity.getFenceRadiusMeters());
        result.put("dynamicMode", activity.isDynamicCheckinEnabled());
        result.put("geofenceEnforced", enforceGeofence);
        return result;
    }

    private Activity validateRegistrationWindow(Long activityId) {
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
        return activity;
    }

    private Registration persistRegistration(Long activityId, Long studentId,
                                             Optional<Registration> existingOpt, LocalDateTime now) {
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
                reg.setStudentId(studentId);
                reg.setStatus(RegistrationStatus.REGISTERED);
                reg.setRegisteredAt(now);
            }
            return registrationRepository.saveAndFlush(reg);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_REGISTRATION", "并发重复报名已被唯一约束拦截");
        }
    }
}
