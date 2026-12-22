package edu.campus.activity.controller;

import edu.campus.activity.model.*;
import edu.campus.activity.repository.*;
import edu.campus.activity.security.AuthHelper;
import edu.campus.activity.security.AuthenticatedUser;
import edu.campus.activity.service.ActivityService;
import edu.campus.activity.service.PosterStorageService;
import edu.campus.activity.service.RegistrationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
public class ActivityController {

    private final ActivityService activityService;
    private final RegistrationService registrationService;
    private final PosterStorageService posterStorageService;
    private final ActivityCategoryRepository categoryRepository;
    private final ActivityRepository activityRepository;
    private final RegistrationRepository registrationRepository;
    private final ActivityNoticeRepository noticeRepository;
    private final ActivityReviewRepository reviewRepository;
    private final AuthHelper authHelper;

    public ActivityController(ActivityService activityService,
                              RegistrationService registrationService,
                              PosterStorageService posterStorageService,
                              ActivityCategoryRepository categoryRepository,
                              ActivityRepository activityRepository,
                              RegistrationRepository registrationRepository,
                              ActivityNoticeRepository noticeRepository,
                              ActivityReviewRepository reviewRepository,
                              AuthHelper authHelper) {
        this.activityService = activityService;
        this.registrationService = registrationService;
        this.posterStorageService = posterStorageService;
        this.categoryRepository = categoryRepository;
        this.activityRepository = activityRepository;
        this.registrationRepository = registrationRepository;
        this.noticeRepository = noticeRepository;
        this.reviewRepository = reviewRepository;
        this.authHelper = authHelper;
    }

    @GetMapping("/categories")
    public Map<String, Object> listCategories() {
        return Map.of("success", true, "data", categoryRepository.findByEnabledTrueOrderByIdAsc());
    }

    @GetMapping("/activities")
    public Map<String, Object> listPublicActivities(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String timeFilter,
            HttpServletRequest request
    ) {
        AuthenticatedUser viewer = authHelper.resolveOptional(request).orElse(null);
        List<Map<String, Object>> list = activityService.listActivities(keyword, categoryId, timeFilter, null, false, viewer);
        return Map.of("success", true, "data", list);
    }

    @GetMapping("/activities/mine")
    public Map<String, Object> listMyOrganizedActivities(HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        List<Map<String, Object>> all = activityService.listActivities(null, null, null, null, true, user);
        List<Map<String, Object>> filtered = all.stream()
                .filter(m -> user.role() == Role.ADMIN || Objects.equals(m.get("organizerId"), user.userId()))
                .toList();
        return Map.of("success", true, "data", filtered);
    }

    @GetMapping("/activities/{id}")
    public Map<String, Object> getActivityDetail(@PathVariable Long id, HttpServletRequest request) {
        AuthenticatedUser viewer = authHelper.resolveOptional(request).orElse(null);
        return Map.of("success", true, "data", activityService.getActivityDetail(id, viewer));
    }

    @PostMapping("/posters/upload")
    public Map<String, Object> uploadPoster(@RequestParam("file") MultipartFile file, HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        String url = posterStorageService.storePoster(file, user);
        return Map.of("success", true, "posterUrl", url);
    }

    @PostMapping("/activities")
    public Map<String, Object> createActivity(@Valid @RequestBody CreateActivityRequest req, HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        Activity created = activityService.createActivity(user, new ActivityService.CreateActivityCommand(
                req.title(),
                req.categoryId(),
                req.description(),
                req.locationName(),
                req.fenceLat(),
                req.fenceLng(),
                req.fenceRadiusMeters(),
                req.eventStartTime(),
                req.eventEndTime(),
                req.regStartTime(),
                req.regEndTime(),
                req.maxCapacity(),
                req.posterUrl()
        ));
        return Map.of("success", true, "message", "活动已创建并提交管理员审核", "data", created);
    }

    @PostMapping("/activities/{id}/register")
    public Map<String, Object> register(@PathVariable Long id, HttpServletRequest request) {
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Registration reg = registrationService.registerSafe(id, student);
        return Map.of("success", true, "message", "报名成功", "data", reg);
    }

    @DeleteMapping("/activities/{id}/register")
    public Map<String, Object> cancelRegistration(@PathVariable Long id, HttpServletRequest request) {
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        registrationService.cancelRegistration(id, student);
        return Map.of("success", true, "message", "已取消报名");
    }

    @PostMapping("/activities/{id}/checkin/open")
    public Map<String, Object> openCheckIn(@PathVariable Long id,
                                           @RequestBody(required = false) OpenCheckInRequest req,
                                           HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        int ttl = (req != null && req.ttlMinutes() != null) ? req.ttlMinutes() : 15;
        String customCode = req != null ? req.customCode() : null;
        return Map.of("success", true, "data", activityService.openCheckIn(id, user, ttl, customCode));
    }

    @PostMapping("/activities/{id}/checkin/close")
    public Map<String, Object> closeCheckIn(@PathVariable Long id, HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        activityService.closeCheckIn(id, user);
        return Map.of("success", true, "message", "现场签到已关闭");
    }

    @PostMapping("/activities/{id}/checkin")
    public Map<String, Object> studentCheckIn(@PathVariable Long id,
                                              @Valid @RequestBody CheckInRequest req,
                                              HttpServletRequest request) {
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        Map<String, Object> res = registrationService.checkIn(id, student, req.code(), req.lat(), req.lng(), true);
        return Map.of("success", true, "message", "现场签到成功", "data", res);
    }

    @PostMapping("/activities/{id}/notices")
    public Map<String, Object> publishNotice(@PathVariable Long id,
                                             @Valid @RequestBody NoticeRequest req,
                                             HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        ActivityNotice notice = activityService.publishNotice(id, user, req.title(), req.content());
        return Map.of("success", true, "message", "活动通知已发布", "data", notice);
    }

    @PostMapping("/activities/{id}/reviews")
    public Map<String, Object> submitReview(@PathVariable Long id,
                                            @Valid @RequestBody ReviewRequest req,
                                            HttpServletRequest request) {
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        ActivityReview review = activityService.submitReview(id, student, req.rating(), req.comment());
        return Map.of("success", true, "message", "评价提交成功", "data", review);
    }

    @GetMapping("/activities/{id}/roster")
    public Map<String, Object> getRoster(@PathVariable Long id, HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        return Map.of("success", true, "data", activityService.getRoster(id, user));
    }

    @GetMapping("/activities/{id}/stats")
    public Map<String, Object> getActivityStats(@PathVariable Long id, HttpServletRequest request) {
        AuthenticatedUser user = authHelper.requireRole(request, Role.ORGANIZER, Role.ADMIN);
        return Map.of("success", true, "data", activityService.getActivityStats(id, user));
    }

    @GetMapping("/student/registrations")
    public Map<String, Object> myRegistrations(HttpServletRequest request) {
        AuthenticatedUser student = authHelper.requireRole(request, Role.STUDENT);
        List<Registration> regs = registrationRepository.findByStudentIdOrderByRegisteredAtDesc(student.userId());
        Map<Long, Activity> actMap = activityRepository.findAll().stream()
                .collect(Collectors.toMap(Activity::getId, Function.identity()));
        List<Long> registeredActIds = regs.stream()
                .filter(r -> r.getStatus() == RegistrationStatus.REGISTERED)
                .map(Registration::getActivityId)
                .toList();
        List<ActivityNotice> notices = registeredActIds.isEmpty()
                ? List.of()
                : noticeRepository.findByActivityIdInOrderByCreatedAtDesc(registeredActIds);

        List<Map<String, Object>> records = regs.stream().map(r -> {
            Activity a = actMap.get(r.getActivityId());
            boolean reviewed = reviewRepository.existsByActivityIdAndStudentId(r.getActivityId(), student.userId());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("registrationId", r.getId());
            item.put("activityId", r.getActivityId());
            item.put("activityTitle", a != null ? a.getTitle() : "未知活动");
            item.put("locationName", a != null ? a.getLocationName() : "");
            item.put("fenceLat", a != null ? a.getFenceLat() : 0.0);
            item.put("fenceLng", a != null ? a.getFenceLng() : 0.0);
            item.put("fenceRadiusMeters", a != null ? a.getFenceRadiusMeters() : 100.0);
            item.put("eventStartTime", a != null ? a.getEventStartTime() : null);
            item.put("eventEndTime", a != null ? a.getEventEndTime() : null);
            item.put("checkinOpen", a != null && a.isCheckinOpen());
            item.put("status", r.getStatus().name());
            item.put("registeredAt", r.getRegisteredAt());
            item.put("cancelledAt", r.getCancelledAt());
            item.put("checkedIn", r.isCheckedIn());
            item.put("checkinTime", r.getCheckinTime());
            item.put("checkinDistanceMeters", r.getCheckinDistanceMeters());
            item.put("reviewed", reviewed);
            return item;
        }).toList();

        List<Map<String, Object>> noticeViews = notices.stream().map(n -> {
            Activity a = actMap.get(n.getActivityId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", n.getId());
            m.put("activityId", n.getActivityId());
            m.put("activityTitle", a != null ? a.getTitle() : "");
            m.put("title", n.getTitle());
            m.put("content", n.getContent());
            m.put("createdAt", n.getCreatedAt());
            return m;
        }).toList();

        return Map.of("success", true, "registrations", records, "notices", noticeViews);
    }

    public record CreateActivityRequest(
            @NotBlank String title,
            @NotNull Long categoryId,
            @NotBlank String description,
            @NotBlank String locationName,
            @NotNull Double fenceLat,
            @NotNull Double fenceLng,
            @NotNull Double fenceRadiusMeters,
            @NotNull LocalDateTime eventStartTime,
            @NotNull LocalDateTime eventEndTime,
            @NotNull LocalDateTime regStartTime,
            @NotNull LocalDateTime regEndTime,
            @NotNull @Min(1) Integer maxCapacity,
            String posterUrl
    ) {}

    public record OpenCheckInRequest(Integer ttlMinutes, String customCode) {}

    public record CheckInRequest(
            @NotBlank(message = "签到码不能为空") String code,
            @NotNull(message = "纬度不能为空") Double lat,
            @NotNull(message = "经度不能为空") Double lng
    ) {}

    public record NoticeRequest(@NotBlank String title, @NotBlank String content) {}

    public record ReviewRequest(@Min(1) @Max(5) int rating, String comment) {}
}
