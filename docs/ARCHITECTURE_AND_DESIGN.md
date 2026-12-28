# 系统架构、数据库 ER 图与核心业务时序设计文档

本文档汇总了「校园活动报名与签到管理系统 v2.0」的核心架构、数据模型和关键技术流程，可直接用于课程设计报告 / 毕业设计论文。

---

## 1. 系统总体架构图（单机部署 + 统一数据库）

```mermaid
flowchart TB
    subgraph Client["Web 前端单页应用 (HTML5 / CSS3 / Vanilla JS)"]
        UI1["学生端: 活动广场 / 候补 / 电子围栏签到 / 评价"]
        UI2["组织者端: 活动发布 / 圆形与多边形围栏绘制 / 30s动态大屏 / 名单CSV"]
        UI3["管理员端: 审核下架 / ECharts风格式数据看板 / 安全审计台账"]
        UI4["实验验证台: V1/V2/V3 并发压测对比"]
    end

    subgraph Security["鉴权与安全防护层"]
        JWT["HS256 JWT + RBAC 角色与归属校验"]
        LoginLock["防撞库登录锁定 (5次/423)"]
        Replay["防重放校验 (Timestamp + Nonce)"]
        RateLimit["滑动窗口限流 (防爆破/429)"]
        Magic["海报上传魔数校验 (Magic Bytes)"]
    end

    subgraph Core["Spring Boot 3 核心业务层"]
        SeatV3["V3 并发门控: SeatCacheService (CAS原子预扣)"]
        RegSvc["RegistrationService (原子SQL / 候补自动递补)"]
        GeoSvc["GeofenceService (Haversine圆形 + Ray-Casting多边形)"]
        TotpSvc["TotpCheckinService (30s滚动HMAC-TOTP)"]
        AuditSvc["AuditLogService (REQUIRES_NEW 独立事务审计)"]
    end

    subgraph DB["统一关系型数据库 (H2 MySQL模式 / MySQL 8.0 InnoDB)"]
        T1[("users / activity_categories")]
        T2[("activities (含围栏与签到配置)")]
        T3[("registrations (UNIQUE activity_id, student_id)")]
        T4[("activity_waitlists / notices / reviews")]
        T5[("security_audit_logs")]
    end

    Client -->|REST API + Bearer JWT| Security
    Security --> Core
    Core --> DB
```

---

## 2. 数据库核心 ER 图

```mermaid
erDiagram
    USERS ||--o{ ACTIVITIES : organizes
    ACTIVITY_CATEGORIES ||--o{ ACTIVITIES : categorizes
    ACTIVITIES ||--o{ REGISTRATIONS : has
    USERS ||--o{ REGISTRATIONS : submits
    ACTIVITIES ||--o{ ACTIVITY_WAITLISTS : queues
    USERS ||--o{ ACTIVITY_WAITLISTS : joins
    ACTIVITIES ||--o{ ACTIVITY_NOTICES : publishes
    ACTIVITIES ||--o{ ACTIVITY_REVIEWS : receives
    USERS ||--o{ ACTIVITY_REVIEWS : writes

    USERS {
        bigint id PK
        varchar username UK
        varchar password_hash
        varchar full_name
        varchar student_no
        varchar department
        varchar role
        boolean enabled
    }

    ACTIVITIES {
        bigint id PK
        varchar title
        bigint category_id FK
        bigint organizer_id FK
        varchar fence_type
        double fence_lat
        double fence_lng
        double fence_radius_meters
        text fence_polygon_json
        int max_capacity
        int registered_count
        varchar status
        boolean checkin_open
        boolean dynamic_checkin_enabled
        varchar checkin_secret
    }

    REGISTRATIONS {
        bigint id PK
        bigint activity_id FK
        bigint student_id FK
        varchar status
        boolean checked_in
        datetime checkin_time
        double checkin_distance_meters
        varchar checkin_device_id
    }

    ACTIVITY_WAITLISTS {
        bigint id PK
        bigint activity_id FK
        bigint student_id FK
        varchar status
        datetime created_at
        datetime promoted_at
    }

    SECURITY_AUDIT_LOGS {
        bigint id PK
        varchar event_type
        varchar severity
        varchar username
        varchar client_ip
        varchar target_resource
        varchar detail
        datetime created_at
    }
```

---

## 3. 高并发抢票三级演进时序图（V3 原子预扣 + DB 兜底）

```mermaid
sequenceDiagram
    actor Student as 并发学生请求 (100线程)
    participant API as ActivityController
    participant Cache as SeatCacheService (V3 CAS门控)
    participant DB as MySQL/H2 (InnoDB行锁+唯一索引)

    Student->>API: POST /api/activities/{id}/register
    API->>Cache: tryPreDeduct(activityId, studentId)
    alt 重复报名或名额已扣完 (余量 <= 0)
        Cache-->>API: DUPLICATE / SOLD_OUT (微秒级快速失败)
        API-->>Student: 409 Conflict (不占用数据库连接)
    else 预扣成功 (remaining CAS -1)
        Cache-->>API: ACQUIRED
        API->>DB: UPDATE activities SET registered_count=registered_count+1 WHERE id=? AND registered_count<max_capacity
        alt 更新成功且插入 registrations 无唯一键冲突
            DB-->>API: Commit OK
            API-->>Student: 200 OK (报名成功)
        else DB 异常或并发冲突回滚
            DB-->>API: Rollback
            API->>Cache: rollbackPreDeduct(activityId, studentId)
            API-->>Student: 409 Conflict
        end
    end
```

---

## 4. 电子围栏 + 30s 动态 TOTP + 防重放防代签签到时序图

```mermaid
sequenceDiagram
    actor Student as 学生客户端
    participant API as ActivityController
    participant Sec as Replay & RateLimiter
    participant Totp as TotpCheckinService
    participant Geo as GeofenceService
    participant DB as Database & AuditLog

    Student->>API: POST /checkin (code, lat, lng, deviceId + Timestamp/Nonce)
    API->>Sec: 校验 Timestamp 窗口 & Nonce 唯一性 + 频率限流
    alt 重放攻击 / 触发限流
        Sec->>DB: 写入 HIGH 级安全审计日志 (REQUIRES_NEW)
        Sec-->>Student: 409 REPLAY_ATTACK / 429 RATE_LIMITED
    end
    API->>Totp: 校验 30s 动态 HMAC-TOTP 码（或静态限时码）
    API->>Geo: 圆形 Haversine 或 多边形 Ray-Casting 射线法校验
    alt 超出电子围栏
        Geo->>DB: 写入 GEOFENCE_VIOLATION (HIGH)
        Geo-->>Student: 403 OUT_OF_GEOFENCE
    end
    API->>DB: 校验同一 deviceId 已签到学生数 <= 2（防代签风控）
    alt 疑似代签
        DB-->>Student: 403 PROXY_CHECKIN_SUSPECTED
    else 全部校验通过
        API->>DB: 原子更新 checked_in = true (WHERE checked_in = false)
        DB-->>Student: 200 OK (返回精确围栏距离与签到时间)
    end
```
