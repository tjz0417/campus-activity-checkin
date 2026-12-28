package edu.campus.activity.service;

import edu.campus.activity.common.ApiException;
import edu.campus.activity.model.*;
import edu.campus.activity.repository.*;
import edu.campus.activity.security.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ActivityService {

    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final SecureRandom random = new SecureRandom();

    private final ActivityRepository activityRepository;
    private final ActivityCategoryRepository categoryRepository;
    private final UserRepository userRepository;
    private final RegistrationRepository registrationRepository;
    private final WaitlistRepository waitlistRepository;
    private final ActivityNoticeRepository noticeRepository;
    private final ActivityReviewRepository reviewRepository;
    private final SecurityAuditLogRepository auditLogRepository;
    private final GeofenceService geofenceService;
    private final TotpCheckinService totpCheckinService;
    private final SeatCacheService seatCacheService;
    private final AuditLogService auditLogService;

    public ActivityService(ActivityRepository activityRepository,
                           ActivityCategoryRepository categoryRepository,
                           UserRepository userRepository,
                           RegistrationRepository registrationRepository,
                           WaitlistRepository waitlistRepository,
                           ActivityNoticeRepository noticeRepository,
                           ActivityReviewRepository reviewRepository,
                           SecurityAuditLogRepository auditLogRepository,
                           GeofenceService geofenceService,
                           TotpCheckinService totpCheckinService,
                           SeatCacheService seatCacheService,
                           AuditLogService auditLogService) {
        this.activityRepository = activityRepository;
        this.categoryRepository = categoryRepository;
        this.userRepository = userRepository;
        this.registrationRepository = registrationRepository;
        this.waitlistRepository = waitlistRepository;
        this.noticeRepository = noticeRepository;
        this.reviewRepository = reviewRepository;
        this.auditLogRepository = auditLogRepository;
        this.geofenceService = geofenceService;
        this.totpCheckinService = totpCheckinService;
        this.seatCacheService = seatCacheService;
        this.auditLogService = auditLogService;
    }

    public List<Map<String, Object>> listActivities(String keyword, Long categoryId, String timeFilter,
                                                    String statusFilter, boolean includeAllStatuses,
                                                    AuthenticatedUser currentUser) {
        List<Activity> all = includeAllStatuses
                ? activityRepository.findAllByOrderByCreatedAtDesc()
                : activityRepository.findByStatusOrderByEventStartTimeAsc(ActivityStatus.APPROVED);

        Map<Long, ActivityCategory> categoryMap = categoryRepository.findAll().stream()
                .collect(Collectors.toMap(ActivityCategory::getId, Function.identity()));
        Map<Long, User> userMap = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        Map<Long, Registration> myRegMap = new HashMap<>();
        Map<Long, WaitlistEntry> myWaitlistMap = new HashMap<>();
        if (currentUser != null && currentUser.role() == Role.STUDENT) {
            registrationRepository.findByStudentIdOrderByRegisteredAtDesc(currentUser.userId())
                    .forEach(r -> myRegMap.put(r.getActivityId(), r));
            waitlistRepository.findByStudentIdOrderByCreatedAtDesc(currentUser.userId())
                    .forEach(w -> myWaitlistMap.put(w.getActivityId(), w));
        }

        LocalDateTime now = LocalDateTime.now();
        return all.stream()
                .filter(a -> statusFilter == null || statusFilter.isBlank() || a.getStatus().name().equalsIgnoreCase(statusFilter))
                .filter(a -> categoryId == null || Objects.equals(a.getCategoryId(), categoryId))
                .filter(a -> {
                    if (keyword == null || keyword.isBlank()) return true;
                    String kw = keyword.trim().toLowerCase(Locale.ROOT);
                    return a.getTitle().toLowerCase(Locale.ROOT).contains(kw)
                            || a.getDescription().toLowerCase(Locale.ROOT).contains(kw)
                            || a.getLocationName().toLowerCase(Locale.ROOT).contains(kw);
                })
                .filter(a -> matchesTimeFilter(a, timeFilter, now))
                .map(a -> toActivityView(a, categoryMap.get(a.getCategoryId()), userMap.get(a.getOrganizerId()),
                        myRegMap.get(a.getId()), myWaitlistMap.get(a.getId()), currentUser))
                .toList();
    }

    public Map<String, Object> getActivityDetail(Long id, AuthenticatedUser currentUser) {
        Activity a = activityRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));
        if (a.getStatus() != ActivityStatus.APPROVED) {
            boolean allowed = currentUser != null && (currentUser.role() == Role.ADMIN
                    || (currentUser.role() == Role.ORGANIZER && Objects.equals(a.getOrganizerId(), currentUser.userId())));
            if (!allowed) {
                throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "该活动尚未公开或已下架");
            }
        }
        ActivityCategory cat = categoryRepository.findById(a.getCategoryId()).orElse(null);
        User org = userRepository.findById(a.getOrganizerId()).orElse(null);
        Registration myReg = (currentUser != null && currentUser.role() == Role.STUDENT)
                ? registrationRepository.findByActivityIdAndStudentId(id, currentUser.userId()).orElse(null)
                : null;
        WaitlistEntry myWl = (currentUser != null && currentUser.role() == Role.STUDENT)
                ? waitlistRepository.findByActivityIdAndStudentId(id, currentUser.userId()).orElse(null)
                : null;

        Map<String, Object> view = toActivityView(a, cat, org, myReg, myWl, currentUser);
        view.put("notices", noticeRepository.findByActivityIdOrderByCreatedAtDesc(id));
        view.put("reviews", listReviewsWithStudentNames(id));
        return view;
    }

    @Transactional
    public Activity createActivity(AuthenticatedUser organizer, ActivityCommand cmd) {
        Activity a = new Activity();
        applyActivityFields(a, cmd);
        a.setOrganizerId(organizer.userId());
        a.setStatus(ActivityStatus.PENDING_APPROVAL);
        a.setCreatedAt(LocalDateTime.now());
        a.setUpdatedAt(LocalDateTime.now());
        Activity saved = activityRepository.save(a);

        auditLogService.record("ACTIVITY_CREATED", "INFO", organizer.username(), organizer.role().name(),
                organizer.clientIp(), "POST /api/activities",
                "创建活动并提交审核: #" + saved.getId() + " " + saved.getTitle() + " (围栏模式: " + saved.getFenceType() + ")");
        return saved;
    }

    /**
     * Allows organizer to edit REJECTED or PENDING_APPROVAL activities and resubmit for admin approval.
     */
    @Transactional
    public Activity updateAndResubmitActivity(Long activityId, AuthenticatedUser organizer, ActivityCommand cmd) {
        Activity a = requireOwnedOrAdmin(activityId, organizer, "PUT /api/activities/" + activityId);
        if (a.getStatus() == ActivityStatus.APPROVED && organizer.role() != Role.ADMIN) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CANNOT_EDIT_APPROVED", "已审核通过并公开的活动不可随意修改，请联系管理员");
        }
        applyActivityFields(a, cmd);
        a.setStatus(ActivityStatus.PENDING_APPROVAL);
        a.setReviewRemark("组织者已修改并重新提交审核");
        a.setUpdatedAt(LocalDateTime.now());
        Activity saved = activityRepository.save(a);
        seatCacheService.invalidate(activityId);

        auditLogService.record("ACTIVITY_RESUBMITTED", "INFO", organizer.username(), organizer.role().name(),
                organizer.clientIp(), "PUT /api/activities/" + activityId,
                "修改并重新提交审核活动 #" + activityId + " " + saved.getTitle());
        return saved;
    }

    private void applyActivityFields(Activity a, ActivityCommand cmd) {
        GeofenceType fenceType = cmd.fenceType() != null ? cmd.fenceType() : GeofenceType.CIRCLE;
        double lat = cmd.fenceLat();
        double lng = cmd.fenceLng();
        if (fenceType == GeofenceType.POLYGON) {
            List<GeofenceService.GeoPoint> pts = geofenceService.parseAndValidatePolygon(cmd.fencePolygonJson());
            GeofenceService.GeoPoint centroid = geofenceService.calculateCentroid(pts);
            lat = centroid.lat();
            lng = centroid.lng();
            a.setFencePolygonJson(cmd.fencePolygonJson());
        } else {
            geofenceService.validateCoordinate(lat, lng);
            if (cmd.fenceRadiusMeters() < 10 || cmd.fenceRadiusMeters() > 5000) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RADIUS", "圆形电子围栏半径须在 10~5000 米之间");
            }
            a.setFencePolygonJson(null);
        }

        if (cmd.maxCapacity() < 1 || cmd.maxCapacity() > 10000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CAPACITY", "人数上限须在 1~10000 之间");
        }
        if (cmd.regEndTime().isBefore(cmd.regStartTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TIME", "报名截止时间不能早于报名开始时间");
        }
        if (cmd.eventEndTime().isBefore(cmd.eventStartTime())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TIME", "活动结束时间不能早于活动开始时间");
        }
        ActivityCategory category = categoryRepository.findById(cmd.categoryId())
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CATEGORY", "活动分类不存在"));
        if (!category.isEnabled()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CATEGORY_DISABLED", "该活动分类已停用");
        }

        a.setTitle(cmd.title().trim());
        a.setCategoryId(cmd.categoryId());
        a.setDescription(cmd.description().trim());
        a.setLocationName(cmd.locationName().trim());
        a.setFenceType(fenceType);
        a.setFenceLat(lat);
        a.setFenceLng(lng);
        a.setFenceRadiusMeters(cmd.fenceRadiusMeters());
        a.setEventStartTime(cmd.eventStartTime());
        a.setEventEndTime(cmd.eventEndTime());
        a.setRegStartTime(cmd.regStartTime());
        a.setRegEndTime(cmd.regEndTime());
        a.setMaxCapacity(cmd.maxCapacity());
        a.setPosterUrl(cmd.posterUrl());
    }

    public Activity requireOwnedOrAdmin(Long activityId, AuthenticatedUser user, String resource) {
        Activity a = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));
        if (user.role() != Role.ADMIN && !Objects.equals(a.getOrganizerId(), user.userId())) {
            auditLogService.record("HORIZONTAL_PRIVILEGE_BLOCKED", "HIGH", user.username(), user.role().name(),
                    user.clientIp(), resource,
                    "水平越权拦截：尝试操作他人创建的活动 #" + activityId);
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "无权操作其他组织者创建的活动");
        }
        return a;
    }

    @Transactional
    public Map<String, Object> openCheckIn(Long activityId, AuthenticatedUser user,
                                           int ttlMinutes, String customCode, boolean dynamicMode) {
        Activity a = requireOwnedOrAdmin(activityId, user, "POST /api/activities/" + activityId + "/checkin/open");
        if (a.getStatus() != ActivityStatus.APPROVED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACTIVITY_NOT_APPROVED", "只有审核通过的活动才能开启签到");
        }
        int effectiveTtl = Math.max(1, Math.min(ttlMinutes, 1440));
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(effectiveTtl);

        a.setCheckinOpen(true);
        a.setDynamicCheckinEnabled(dynamicMode);
        a.setCheckinCodeExpiresAt(expiresAt);

        String displayCode;
        if (dynamicMode) {
            if (a.getCheckinSecret() == null || a.getCheckinSecret().isBlank()) {
                a.setCheckinSecret(totpCheckinService.generateSecret());
            }
            displayCode = totpCheckinService.currentCode(a.getCheckinSecret());
            a.setCheckinCode(displayCode);
        } else {
            displayCode = (customCode != null && !customCode.isBlank())
                    ? customCode.trim().toUpperCase(Locale.ROOT)
                    : generateCode(6);
            a.setCheckinCode(displayCode);
        }
        a.setUpdatedAt(LocalDateTime.now());
        activityRepository.save(a);

        auditLogService.record("CHECKIN_OPENED", "INFO", user.username(), user.role().name(),
                user.clientIp(), "POST /api/activities/" + activityId + "/checkin/open",
                "开启活动 #" + activityId + " 签到（模式=" + (dynamicMode ? "30s动态TOTP" : "静态限时码") + "，有效期 " + effectiveTtl + " 分钟）");

        return buildLiveCodeResponse(a, displayCode);
    }

    public Map<String, Object> getLiveCheckInCode(Long activityId, AuthenticatedUser user) {
        Activity a = requireOwnedOrAdmin(activityId, user, "GET /api/activities/" + activityId + "/checkin/live-code");
        if (!a.isCheckinOpen()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CHECKIN_CLOSED", "当前活动尚未开启签到");
        }
        String code = (a.isDynamicCheckinEnabled() && a.getCheckinSecret() != null)
                ? totpCheckinService.currentCode(a.getCheckinSecret())
                : a.getCheckinCode();
        return buildLiveCodeResponse(a, code);
    }

    private Map<String, Object> buildLiveCodeResponse(Activity a, String code) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("activityId", a.getId());
        res.put("title", a.getTitle());
        res.put("checkinOpen", a.isCheckinOpen());
        res.put("dynamicMode", a.isDynamicCheckinEnabled());
        res.put("checkinCode", code);
        res.put("expiresAt", a.getCheckinCodeExpiresAt() != null ? a.getCheckinCodeExpiresAt().toString() : null);
        res.put("stepSeconds", totpCheckinService.getStepSeconds());
        res.put("remainingSeconds", a.isDynamicCheckinEnabled() ? totpCheckinService.remainingSeconds() : 0);
        res.put("qrPayload", "CAMPUS_CHECKIN|ACT=" + a.getId() + "|CODE=" + code + "|STEP=" + totpCheckinService.currentStep());
        return res;
    }

    @Transactional
    public void closeCheckIn(Long activityId, AuthenticatedUser user) {
        Activity a = requireOwnedOrAdmin(activityId, user, "POST /api/activities/" + activityId + "/checkin/close");
        a.setCheckinOpen(false);
        a.setUpdatedAt(LocalDateTime.now());
        activityRepository.save(a);
    }

    @Transactional
    public ActivityNotice publishNotice(Long activityId, AuthenticatedUser user, String title, String content) {
        requireOwnedOrAdmin(activityId, user, "POST /api/activities/" + activityId + "/notices");
        ActivityNotice notice = new ActivityNotice();
        notice.setActivityId(activityId);
        notice.setPublisherId(user.userId());
        notice.setTitle(title.trim());
        notice.setContent(content.trim());
        notice.setCreatedAt(LocalDateTime.now());
        return noticeRepository.save(notice);
    }

    @Transactional
    public ActivityReview submitReview(Long activityId, AuthenticatedUser student, int rating, String comment) {
        if (rating < 1 || rating > 5) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RATING", "评分须在 1~5 分之间");
        }
        Activity activity = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));
        Registration reg = registrationRepository.findByActivityIdAndStudentId(activityId, student.userId())
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN, "NOT_PARTICIPATED", "仅参与该活动的学生可以评价"));
        if (reg.getStatus() != RegistrationStatus.REGISTERED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "NOT_PARTICIPATED", "报名已取消，无法评价");
        }
        if (LocalDateTime.now().isBefore(activity.getEventEndTime()) && !reg.isCheckedIn()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EVENT_NOT_ENDED", "请在活动结束或完成签到后再提交评价");
        }
        if (reviewRepository.existsByActivityIdAndStudentId(activityId, student.userId())) {
            throw new ApiException(HttpStatus.CONFLICT, "ALREADY_REVIEWED", "您已评价过该活动");
        }

        ActivityReview review = new ActivityReview();
        review.setActivityId(activityId);
        review.setStudentId(student.userId());
        review.setRating(rating);
        review.setComment(comment != null ? comment.trim() : "");
        review.setCreatedAt(LocalDateTime.now());
        return reviewRepository.save(review);
    }

    @Transactional
    public Activity reviewActivity(Long activityId, AuthenticatedUser admin, ActivityStatus targetStatus, String remark) {
        Activity a = activityRepository.findById(activityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "活动不存在"));
        a.setStatus(targetStatus);
        a.setReviewRemark(remark);
        if (targetStatus == ActivityStatus.TAKEDOWN || targetStatus == ActivityStatus.REJECTED) {
            a.setCheckinOpen(false);
        }
        a.setUpdatedAt(LocalDateTime.now());
        Activity saved = activityRepository.save(a);
        seatCacheService.invalidate(activityId);

        auditLogService.record("ACTIVITY_STATUS_" + targetStatus.name(), "INFO", admin.username(), admin.role().name(),
                admin.clientIp(), "POST /api/admin/activities/" + activityId + "/status",
                "活动 #" + activityId + " 状态变更为 " + targetStatus + "，备注: " + (remark != null ? remark : ""));
        return saved;
    }

    public List<Map<String, Object>> getRoster(Long activityId, AuthenticatedUser user) {
        requireOwnedOrAdmin(activityId, user, "GET /api/activities/" + activityId + "/roster");
        List<Registration> regs = registrationRepository.findByActivityIdOrderByRegisteredAtDesc(activityId);
        Map<Long, User> userMap = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));

        return regs.stream().map(r -> {
            User stu = userMap.get(r.getStudentId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("registrationId", r.getId());
            row.put("studentId", r.getStudentId());
            row.put("username", stu != null ? stu.getUsername() : "unknown");
            row.put("fullName", stu != null ? stu.getFullName() : "未知");
            row.put("studentNo", stu != null ? stu.getStudentNo() : "");
            row.put("department", stu != null ? stu.getDepartment() : "");
            row.put("status", r.getStatus().name());
            row.put("registeredAt", r.getRegisteredAt());
            row.put("checkedIn", r.isCheckedIn());
            row.put("checkinTime", r.getCheckinTime());
            row.put("checkinDistanceMeters", r.getCheckinDistanceMeters());
            row.put("checkinDeviceId", r.getCheckinDeviceId());
            return row;
        }).toList();
    }

    public String exportRosterCsv(Long activityId, AuthenticatedUser user) {
        List<Map<String, Object>> roster = getRoster(activityId, user);
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("用户名,姓名,学号,学院,报名状态,报名时间,是否签到,签到时间,电子围栏距离(米),签到设备指纹\n");
        for (Map<String, Object> r : roster) {
            sb.append(csvCell(r.get("username"))).append(',')
              .append(csvCell(r.get("fullName"))).append(',')
              .append(csvCell(r.get("studentNo"))).append(',')
              .append(csvCell(r.get("department"))).append(',')
              .append(csvCell(r.get("status"))).append(',')
              .append(csvCell(r.get("registeredAt"))).append(',')
              .append(Boolean.TRUE.equals(r.get("checkedIn")) ? "已签到" : "未签到").append(',')
              .append(csvCell(r.get("checkinTime"))).append(',')
              .append(csvCell(r.get("checkinDistanceMeters"))).append(',')
              .append(csvCell(r.get("checkinDeviceId"))).append('\n');
        }
        return sb.toString();
    }

    public String exportAuditLogsCsv() {
        List<SecurityAuditLog> logs = auditLogRepository.findTop100ByOrderByCreatedAtDesc();
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("时间,严重级别,事件类型,用户名,角色,客户端IP,目标接口,详细信息\n");
        for (SecurityAuditLog l : logs) {
            sb.append(csvCell(l.getCreatedAt())).append(',')
              .append(csvCell(l.getSeverity())).append(',')
              .append(csvCell(l.getEventType())).append(',')
              .append(csvCell(l.getUsername())).append(',')
              .append(csvCell(l.getUserRole())).append(',')
              .append(csvCell(l.getClientIp())).append(',')
              .append(csvCell(l.getTargetResource())).append(',')
              .append(csvCell(l.getDetail())).append('\n');
        }
        return sb.toString();
    }

    private String csvCell(Object value) {
        if (value == null) return "";
        String s = String.valueOf(value).replace("\"", "\"\"");
        return "\"" + s + "\"";
    }

    public Map<String, Object> getActivityStats(Long activityId, AuthenticatedUser user) {
        Activity a = requireOwnedOrAdmin(activityId, user, "GET /api/activities/" + activityId + "/stats");
        long registered = registrationRepository.countByActivityIdAndStatus(activityId, RegistrationStatus.REGISTERED);
        long checkedIn = registrationRepository.countByActivityIdAndStatusAndCheckedInTrue(activityId, RegistrationStatus.REGISTERED);
        long waiting = waitlistRepository.countByActivityIdAndStatus(activityId, WaitlistStatus.WAITING);
        double attendanceRate = registered == 0 ? 0.0 : Math.round((checkedIn * 10000.0) / registered) / 100.0;
        List<Map<String, Object>> reviews = listReviewsWithStudentNames(activityId);
        double avgRating = reviews.isEmpty() ? 0.0 : Math.round(
                reviews.stream().mapToInt(r -> (int) r.get("rating")).average().orElse(0.0) * 100.0) / 100.0;

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("activityId", activityId);
        stats.put("title", a.getTitle());
        stats.put("maxCapacity", a.getMaxCapacity());
        stats.put("registeredCount", registered);
        stats.put("checkedInCount", checkedIn);
        stats.put("waitlistCount", waiting);
        stats.put("attendanceRate", attendanceRate);
        stats.put("reviewCount", reviews.size());
        stats.put("averageRating", avgRating);
        stats.put("reviews", reviews);
        return stats;
    }

    public Map<String, Object> getCampusWideStats() {
        List<Activity> activities = activityRepository.findAll();
        Map<Long, ActivityCategory> catMap = categoryRepository.findAll().stream()
                .collect(Collectors.toMap(ActivityCategory::getId, Function.identity()));

        long totalRegistered = registrationRepository.countByStatus(RegistrationStatus.REGISTERED);
        long totalCheckedIn = registrationRepository.countByStatusAndCheckedInTrue(RegistrationStatus.REGISTERED);
        double overallAttendance = totalRegistered == 0 ? 0.0 : Math.round((totalCheckedIn * 10000.0) / totalRegistered) / 100.0;

        Map<String, Long> byStatus = activities.stream()
                .collect(Collectors.groupingBy(a -> a.getStatus().name(), Collectors.counting()));
        Map<String, Long> byCategory = activities.stream()
                .collect(Collectors.groupingBy(a -> {
                    ActivityCategory c = catMap.get(a.getCategoryId());
                    return c != null ? c.getName() : "未分类";
                }, Collectors.counting()));

        List<SecurityAuditLog> recentAudit = auditLogRepository.findTop100ByOrderByCreatedAtDesc();
        Map<String, Long> auditBySeverity = recentAudit.stream()
                .collect(Collectors.groupingBy(SecurityAuditLog::getSeverity, Collectors.counting()));
        Map<String, Long> auditByEvent = recentAudit.stream()
                .collect(Collectors.groupingBy(SecurityAuditLog::getEventType, Collectors.counting()));

        List<Map<String, Object>> activityBreakdown = activities.stream().map(a -> {
            long reg = registrationRepository.countByActivityIdAndStatus(a.getId(), RegistrationStatus.REGISTERED);
            long chk = registrationRepository.countByActivityIdAndStatusAndCheckedInTrue(a.getId(), RegistrationStatus.REGISTERED);
            double rate = reg == 0 ? 0.0 : Math.round((chk * 10000.0) / reg) / 100.0;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", a.getId());
            item.put("title", a.getTitle());
            item.put("status", a.getStatus().name());
            item.put("fenceType", a.getFenceType().name());
            item.put("maxCapacity", a.getMaxCapacity());
            item.put("registeredCount", reg);
            item.put("checkedInCount", chk);
            item.put("attendanceRate", rate);
            return item;
        }).toList();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalActivities", activities.size());
        summary.put("totalUsers", userRepository.count());
        summary.put("totalRegistrations", totalRegistered);
        summary.put("totalCheckins", totalCheckedIn);
        summary.put("overallAttendanceRate", overallAttendance);
        summary.put("activitiesByStatus", byStatus);
        summary.put("activitiesByCategory", byCategory);
        summary.put("auditBySeverity", auditBySeverity);
        summary.put("auditByEvent", auditByEvent);
        summary.put("activityBreakdown", activityBreakdown);
        return summary;
    }

    public List<Map<String, Object>> listReviewsWithStudentNames(Long activityId) {
        List<ActivityReview> reviews = reviewRepository.findByActivityIdOrderByCreatedAtDesc(activityId);
        Map<Long, User> userMap = userRepository.findAll().stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        return reviews.stream().map(r -> {
            User stu = userMap.get(r.getStudentId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("studentId", r.getStudentId());
            m.put("studentName", stu != null ? stu.getFullName() : "匿名学生");
            m.put("rating", r.getRating());
            m.put("comment", r.getComment());
            m.put("createdAt", r.getCreatedAt());
            return m;
        }).toList();
    }

    private boolean matchesTimeFilter(Activity a, String timeFilter, LocalDateTime now) {
        if (timeFilter == null || timeFilter.isBlank() || "ALL".equalsIgnoreCase(timeFilter)) {
            return true;
        }
        return switch (timeFilter.toUpperCase(Locale.ROOT)) {
            case "ENROLLING" -> !now.isBefore(a.getRegStartTime()) && !now.isAfter(a.getRegEndTime());
            case "UPCOMING" -> now.isBefore(a.getEventStartTime());
            case "ONGOING" -> !now.isBefore(a.getEventStartTime()) && !now.isAfter(a.getEventEndTime());
            case "ENDED" -> now.isAfter(a.getEventEndTime());
            default -> true;
        };
    }

    private Map<String, Object> toActivityView(Activity a, ActivityCategory cat, User organizer,
                                               Registration myReg, WaitlistEntry myWl, AuthenticatedUser viewer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("title", a.getTitle());
        m.put("categoryId", a.getCategoryId());
        m.put("categoryName", cat != null ? cat.getName() : "未分类");
        m.put("organizerId", a.getOrganizerId());
        m.put("organizerName", organizer != null ? organizer.getFullName() : "未知组织者");
        m.put("description", a.getDescription());
        m.put("locationName", a.getLocationName());
        m.put("fenceType", a.getFenceType().name());
        m.put("fenceLat", a.getFenceLat());
        m.put("fenceLng", a.getFenceLng());
        m.put("fenceRadiusMeters", a.getFenceRadiusMeters());
        m.put("fencePolygonJson", a.getFencePolygonJson());
        m.put("eventStartTime", a.getEventStartTime());
        m.put("eventEndTime", a.getEventEndTime());
        m.put("regStartTime", a.getRegStartTime());
        m.put("regEndTime", a.getRegEndTime());
        m.put("maxCapacity", a.getMaxCapacity());
        m.put("registeredCount", a.getRegisteredCount());
        m.put("remainingSeats", Math.max(0, a.getMaxCapacity() - a.getRegisteredCount()));
        m.put("waitlistCount", waitlistRepository.countByActivityIdAndStatus(a.getId(), WaitlistStatus.WAITING));
        m.put("posterUrl", a.getPosterUrl());
        m.put("status", a.getStatus().name());
        m.put("reviewRemark", a.getReviewRemark());
        m.put("checkinOpen", a.isCheckinOpen());
        m.put("dynamicCheckinEnabled", a.isDynamicCheckinEnabled());
        m.put("checkinCodeExpiresAt", a.getCheckinCodeExpiresAt());

        boolean isOwnerOrAdmin = viewer != null && (viewer.role() == Role.ADMIN
                || (viewer.role() == Role.ORGANIZER && Objects.equals(viewer.userId(), a.getOrganizerId())));
        if (isOwnerOrAdmin) {
            String liveCode = (a.isDynamicCheckinEnabled() && a.getCheckinSecret() != null)
                    ? totpCheckinService.currentCode(a.getCheckinSecret())
                    : a.getCheckinCode();
            m.put("checkinCode", liveCode);
        }

        if (myReg != null) {
            Map<String, Object> regInfo = new LinkedHashMap<>();
            regInfo.put("status", myReg.getStatus().name());
            regInfo.put("registeredAt", myReg.getRegisteredAt());
            regInfo.put("checkedIn", myReg.isCheckedIn());
            regInfo.put("checkinTime", myReg.getCheckinTime());
            regInfo.put("checkinDistanceMeters", myReg.getCheckinDistanceMeters());
            m.put("myRegistration", regInfo);
        }
        if (myWl != null && myWl.getStatus() == WaitlistStatus.WAITING) {
            List<WaitlistEntry> queue = waitlistRepository.findByActivityIdAndStatusOrderByCreatedAtAsc(a.getId(), WaitlistStatus.WAITING);
            int pos = 1;
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).getStudentId().equals(myWl.getStudentId())) {
                    pos = i + 1;
                    break;
                }
            }
            m.put("myWaitlist", Map.of("status", "WAITING", "position", pos));
        }
        return m;
    }

    private String generateCode(int len) {
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        }
        return sb.toString();
    }

    public record ActivityCommand(
            String title,
            Long categoryId,
            String description,
            String locationName,
            GeofenceType fenceType,
            double fenceLat,
            double fenceLng,
            double fenceRadiusMeters,
            String fencePolygonJson,
            LocalDateTime eventStartTime,
            LocalDateTime eventEndTime,
            LocalDateTime regStartTime,
            LocalDateTime regEndTime,
            int maxCapacity,
            String posterUrl
    ) {}
}
