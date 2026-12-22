package edu.campus.activity.config;

import edu.campus.activity.model.*;
import edu.campus.activity.repository.*;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Component
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final ActivityCategoryRepository categoryRepository;
    private final ActivityRepository activityRepository;
    private final RegistrationRepository registrationRepository;
    private final ActivityNoticeRepository noticeRepository;
    private final ActivityReviewRepository reviewRepository;
    private final PasswordEncoder passwordEncoder;

    public DataInitializer(UserRepository userRepository,
                           ActivityCategoryRepository categoryRepository,
                           ActivityRepository activityRepository,
                           RegistrationRepository registrationRepository,
                           ActivityNoticeRepository noticeRepository,
                           ActivityReviewRepository reviewRepository,
                           PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.categoryRepository = categoryRepository;
        this.activityRepository = activityRepository;
        this.registrationRepository = registrationRepository;
        this.noticeRepository = noticeRepository;
        this.reviewRepository = reviewRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    public void run(String... args) {
        if (userRepository.count() > 0) {
            return;
        }

        // 1. Seed Categories
        ActivityCategory lecture = saveCategory("学术讲座", "专家报告、前沿技术分享与专题论坛");
        ActivityCategory contest = saveCategory("学科竞赛", "编程、数学建模、机器人与创新竞赛");
        ActivityCategory culture = saveCategory("文体艺术", "音乐节、运动会、社团文化展演");
        saveCategory("志愿公益", "校园环保、支教与公益服务活动");
        saveCategory("创新创业", "创业路演、项目孵化与校友沙龙");

        // 2. Seed Core Accounts
        User admin = saveUser("admin", "admin123", "校团委系统管理员", "ADM001", "学校信息化办公室", Role.ADMIN);
        User org1 = saveUser("org1", "org123", "计算机学院团委", "ORG001", "计算机与软件学院", Role.ORGANIZER);
        User org2 = saveUser("org2", "org123", "校学生会文体部", "ORG002", "校学生会", Role.ORGANIZER);
        User stu1 = saveUser("stu1", "stu123", "张明远", "202401001", "计算机科学与技术", Role.STUDENT);
        User stu2 = saveUser("stu2", "stu123", "李思琪", "202401002", "软件工程", Role.STUDENT);

        // 3. Seed 50 Load-Test Student Accounts (load01 .. load50 / load123) for Concurrency Verification
        String loadPwdHash = passwordEncoder.encode("load123");
        for (int i = 1; i <= 50; i++) {
            String uname = String.format("load%02d", i);
            User u = new User();
            u.setUsername(uname);
            u.setPasswordHash(loadPwdHash);
            u.setFullName("压测学生" + String.format("%02d", i));
            u.setStudentNo(String.format("202499%03d", i));
            u.setDepartment("并发测试学院");
            u.setRole(Role.STUDENT);
            u.setEnabled(true);
            userRepository.save(u);
        }

        LocalDateTime now = LocalDateTime.now();

        // 4. Seed Demo Activities covering full lifecycle
        // Activity 1: Approved + Open Registration + Active Geofenced Check-in
        Activity a1 = new Activity();
        a1.setTitle("AI 大模型与分布式系统前沿技术讲座");
        a1.setCategoryId(lecture.getId());
        a1.setOrganizerId(org1.getId());
        a1.setDescription("特邀行业资深架构师分享大模型推理加速、高并发限流与校园智能应用落地实践。现场签到需在学术大礼堂 100 米电子围栏内完成。");
        a1.setLocationName("中心校区学术大礼堂");
        a1.setFenceLat(31.230400);
        a1.setFenceLng(121.473700);
        a1.setFenceRadiusMeters(100.0);
        a1.setRegStartTime(now.minusDays(2));
        a1.setRegEndTime(now.plusDays(5));
        a1.setEventStartTime(now.minusHours(1));
        a1.setEventEndTime(now.plusHours(4));
        a1.setMaxCapacity(50);
        a1.setRegisteredCount(1);
        a1.setStatus(ActivityStatus.APPROVED);
        a1.setReviewRemark("审核通过，准予面向全校开放");
        a1.setCheckinOpen(true);
        a1.setCheckinCode("AI2026");
        a1.setCheckinCodeExpiresAt(now.plusHours(12));
        a1 = activityRepository.save(a1);

        Registration r1 = new Registration();
        r1.setActivityId(a1.getId());
        r1.setStudentId(stu1.getId());
        r1.setStatus(RegistrationStatus.REGISTERED);
        r1.setRegisteredAt(now.minusHours(3));
        registrationRepository.save(r1);

        ActivityNotice n1 = new ActivityNotice();
        n1.setActivityId(a1.getId());
        n1.setPublisherId(org1.getId());
        n1.setTitle("入场与现场电子围栏签到提醒");
        n1.setContent("请已报名同学提前 15 分钟到达中心校区学术大礼堂，现场大屏将展示动态签到码，需在 100 米电子围栏范围内完成定位签到。");
        noticeRepository.save(n1);

        // Activity 2: Approved + Open Registration (upcoming)
        Activity a2 = new Activity();
        a2.setTitle("秋季校园荧光夜跑挑战赛");
        a2.setCategoryId(culture.getId());
        a2.setOrganizerId(org2.getId());
        a2.setDescription("5 公里环校荧光夜跑，提供荧光手环、补给站与完赛纪念徽章！名额有限，先到先得。");
        a2.setLocationName("东区标准田径场");
        a2.setFenceLat(31.233000);
        a2.setFenceLng(121.476500);
        a2.setFenceRadiusMeters(150.0);
        a2.setRegStartTime(now.minusDays(1));
        a2.setRegEndTime(now.plusDays(7));
        a2.setEventStartTime(now.plusDays(8));
        a2.setEventEndTime(now.plusDays(8).plusHours(3));
        a2.setMaxCapacity(30);
        a2.setRegisteredCount(0);
        a2.setStatus(ActivityStatus.APPROVED);
        a2.setReviewRemark("符合安全规范，审核通过");
        activityRepository.save(a2);

        // Activity 3: Pending Admin Approval
        Activity a3 = new Activity();
        a3.setTitle("2026 全国大学生算法设计校内选拔赛");
        a3.setCategoryId(contest.getId());
        a3.setOrganizerId(org1.getId());
        a3.setDescription("ACM/ICPC 赛制，5 小时现场机试，选拔校队正式成员并颁发校级奖项证书。");
        a3.setLocationName("信息楼公共机房 B302");
        a3.setFenceLat(31.229200);
        a3.setFenceLng(121.471200);
        a3.setFenceRadiusMeters(80.0);
        a3.setRegStartTime(now.plusHours(1));
        a3.setRegEndTime(now.plusDays(10));
        a3.setEventStartTime(now.plusDays(12));
        a3.setEventEndTime(now.plusDays(12).plusHours(5));
        a3.setMaxCapacity(80);
        a3.setRegisteredCount(0);
        a3.setStatus(ActivityStatus.PENDING_APPROVAL);
        activityRepository.save(a3);

        // Activity 4: Completed Activity with Check-in & Review for Analytics
        Activity a4 = new Activity();
        a4.setTitle("校园十佳歌手年度总决赛");
        a4.setCategoryId(culture.getId());
        a4.setOrganizerId(org2.getId());
        a4.setDescription("年度最具人气校园音乐盛典，十强选手巅峰对决，现场观众参与投票与互动抽奖。");
        a4.setLocationName("大学生活动中心剧场");
        a4.setFenceLat(31.231500);
        a4.setFenceLng(121.472100);
        a4.setFenceRadiusMeters(120.0);
        a4.setRegStartTime(now.minusDays(10));
        a4.setRegEndTime(now.minusDays(3));
        a4.setEventStartTime(now.minusDays(2));
        a4.setEventEndTime(now.minusDays(2).plusHours(3));
        a4.setMaxCapacity(100);
        a4.setRegisteredCount(2);
        a4.setStatus(ActivityStatus.APPROVED);
        a4.setReviewRemark("审核通过");
        a4 = activityRepository.save(a4);

        Registration r4a = new Registration();
        r4a.setActivityId(a4.getId());
        r4a.setStudentId(stu1.getId());
        r4a.setStatus(RegistrationStatus.REGISTERED);
        r4a.setRegisteredAt(now.minusDays(6));
        r4a.setCheckedIn(true);
        r4a.setCheckinTime(now.minusDays(2).plusMinutes(10));
        r4a.setCheckinLat(31.231520);
        r4a.setCheckinLng(121.472110);
        r4a.setCheckinDistanceMeters(2.4);
        registrationRepository.save(r4a);

        Registration r4b = new Registration();
        r4b.setActivityId(a4.getId());
        r4b.setStudentId(stu2.getId());
        r4b.setStatus(RegistrationStatus.REGISTERED);
        r4b.setRegisteredAt(now.minusDays(5));
        r4b.setCheckedIn(false);
        registrationRepository.save(r4b);

        ActivityReview rev = new ActivityReview();
        rev.setActivityId(a4.getId());
        rev.setStudentId(stu1.getId());
        rev.setRating(5);
        rev.setComment("现场氛围超级燃！电子围栏签到也很流畅，没有排队拥堵！");
        rev.setCreatedAt(now.minusDays(1));
        reviewRepository.save(rev);
    }

    private ActivityCategory saveCategory(String name, String desc) {
        ActivityCategory c = new ActivityCategory();
        c.setName(name);
        c.setDescription(desc);
        c.setEnabled(true);
        return categoryRepository.save(c);
    }

    private User saveUser(String username, String rawPwd, String fullName, String studentNo, String dept, Role role) {
        User u = new User();
        u.setUsername(username);
        u.setPasswordHash(passwordEncoder.encode(rawPwd));
        u.setFullName(fullName);
        u.setStudentNo(studentNo);
        u.setDepartment(dept);
        u.setRole(role);
        u.setEnabled(true);
        return userRepository.save(u);
    }
}
