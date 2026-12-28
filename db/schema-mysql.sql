-- Campus Activity Registration & Check-in System (MySQL 8.0 Reference DDL - v2.0)
CREATE DATABASE IF NOT EXISTS campus_activity DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE campus_activity;

CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(120) NOT NULL,
    full_name VARCHAR(64) NOT NULL,
    student_no VARCHAR(32),
    department VARCHAR(100),
    role VARCHAR(20) NOT NULL COMMENT 'STUDENT, ORGANIZER, ADMIN',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS activity_categories (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(64) NOT NULL UNIQUE,
    description VARCHAR(255),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS activities (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    title VARCHAR(128) NOT NULL,
    category_id BIGINT NOT NULL,
    organizer_id BIGINT NOT NULL,
    description TEXT NOT NULL,
    location_name VARCHAR(128) NOT NULL,
    fence_type VARCHAR(16) NOT NULL DEFAULT 'CIRCLE' COMMENT 'CIRCLE or POLYGON',
    fence_lat DOUBLE NOT NULL,
    fence_lng DOUBLE NOT NULL,
    fence_radius_meters DOUBLE NOT NULL DEFAULT 100.0,
    fence_polygon_json TEXT COMMENT 'JSON array of {lat, lng} vertices for POLYGON geofence',
    event_start_time DATETIME NOT NULL,
    event_end_time DATETIME NOT NULL,
    reg_start_time DATETIME NOT NULL,
    reg_end_time DATETIME NOT NULL,
    max_capacity INT NOT NULL,
    registered_count INT NOT NULL DEFAULT 0,
    poster_url VARCHAR(255),
    status VARCHAR(32) NOT NULL COMMENT 'PENDING_APPROVAL, APPROVED, REJECTED, TAKEDOWN',
    review_remark VARCHAR(255),
    checkin_open BOOLEAN NOT NULL DEFAULT FALSE,
    checkin_code VARCHAR(32),
    checkin_code_expires_at DATETIME,
    dynamic_checkin_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    checkin_secret VARCHAR(64),
    version BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL,
    updated_at DATETIME NOT NULL,
    CONSTRAINT fk_activity_category FOREIGN KEY (category_id) REFERENCES activity_categories(id),
    CONSTRAINT fk_activity_organizer FOREIGN KEY (organizer_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS registrations (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    activity_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL COMMENT 'REGISTERED, CANCELLED',
    registered_at DATETIME NOT NULL,
    cancelled_at DATETIME,
    checked_in BOOLEAN NOT NULL DEFAULT FALSE,
    checkin_time DATETIME,
    checkin_lat DOUBLE,
    checkin_lng DOUBLE,
    checkin_distance_meters DOUBLE,
    checkin_device_id VARCHAR(128),
    UNIQUE KEY uk_activity_student (activity_id, student_id),
    CONSTRAINT fk_reg_activity FOREIGN KEY (activity_id) REFERENCES activities(id),
    CONSTRAINT fk_reg_student FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS activity_waitlists (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    activity_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL COMMENT 'WAITING, PROMOTED, CANCELLED',
    created_at DATETIME NOT NULL,
    promoted_at DATETIME,
    UNIQUE KEY uk_waitlist_activity_student (activity_id, student_id),
    CONSTRAINT fk_waitlist_activity FOREIGN KEY (activity_id) REFERENCES activities(id),
    CONSTRAINT fk_waitlist_student FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS activity_notices (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    activity_id BIGINT NOT NULL,
    publisher_id BIGINT NOT NULL,
    title VARCHAR(128) NOT NULL,
    content TEXT NOT NULL,
    created_at DATETIME NOT NULL,
    CONSTRAINT fk_notice_activity FOREIGN KEY (activity_id) REFERENCES activities(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS activity_reviews (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    activity_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    rating INT NOT NULL,
    comment TEXT,
    created_at DATETIME NOT NULL,
    UNIQUE KEY uk_review_activity_student (activity_id, student_id),
    CONSTRAINT fk_review_activity FOREIGN KEY (activity_id) REFERENCES activities(id),
    CONSTRAINT fk_review_student FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS security_audit_logs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    severity VARCHAR(16) NOT NULL COMMENT 'INFO, WARN, HIGH',
    username VARCHAR(64),
    user_role VARCHAR(20),
    client_ip VARCHAR(64),
    target_resource VARCHAR(128),
    detail VARCHAR(512),
    created_at DATETIME NOT NULL
) ENGINE=InnoDB;
