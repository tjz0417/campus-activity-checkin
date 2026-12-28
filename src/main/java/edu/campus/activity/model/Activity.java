package edu.campus.activity.model;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "activities")
public class Activity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 128)
    private String title;

    @Column(name = "category_id", nullable = false)
    private Long categoryId;

    @Column(name = "organizer_id", nullable = false)
    private Long organizerId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String description;

    @Column(name = "location_name", nullable = false, length = 128)
    private String locationName;

    @Enumerated(EnumType.STRING)
    @Column(name = "fence_type", nullable = false, length = 16)
    private GeofenceType fenceType = GeofenceType.CIRCLE;

    @Column(name = "fence_lat", nullable = false)
    private double fenceLat;

    @Column(name = "fence_lng", nullable = false)
    private double fenceLng;

    @Column(name = "fence_radius_meters", nullable = false)
    private double fenceRadiusMeters = 100.0;

    @Column(name = "fence_polygon_json", columnDefinition = "TEXT")
    private String fencePolygonJson;

    @Column(name = "event_start_time", nullable = false)
    private LocalDateTime eventStartTime;

    @Column(name = "event_end_time", nullable = false)
    private LocalDateTime eventEndTime;

    @Column(name = "reg_start_time", nullable = false)
    private LocalDateTime regStartTime;

    @Column(name = "reg_end_time", nullable = false)
    private LocalDateTime regEndTime;

    @Column(name = "max_capacity", nullable = false)
    private int maxCapacity;

    @Column(name = "registered_count", nullable = false)
    private int registeredCount = 0;

    @Column(name = "poster_url", length = 255)
    private String posterUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ActivityStatus status = ActivityStatus.PENDING_APPROVAL;

    @Column(name = "review_remark", length = 255)
    private String reviewRemark;

    @Column(name = "checkin_open", nullable = false)
    private boolean checkinOpen = false;

    @Column(name = "checkin_code", length = 32)
    private String checkinCode;

    @Column(name = "checkin_code_expires_at")
    private LocalDateTime checkinCodeExpiresAt;

    @Column(name = "dynamic_checkin_enabled", nullable = false)
    private boolean dynamicCheckinEnabled = false;

    @Column(name = "checkin_secret", length = 64)
    private String checkinSecret;

    @Version
    private Long version = 0L;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }

    public Long getOrganizerId() { return organizerId; }
    public void setOrganizerId(Long organizerId) { this.organizerId = organizerId; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getLocationName() { return locationName; }
    public void setLocationName(String locationName) { this.locationName = locationName; }

    public GeofenceType getFenceType() { return fenceType; }
    public void setFenceType(GeofenceType fenceType) { this.fenceType = fenceType != null ? fenceType : GeofenceType.CIRCLE; }

    public double getFenceLat() { return fenceLat; }
    public void setFenceLat(double fenceLat) { this.fenceLat = fenceLat; }

    public double getFenceLng() { return fenceLng; }
    public void setFenceLng(double fenceLng) { this.fenceLng = fenceLng; }

    public double getFenceRadiusMeters() { return fenceRadiusMeters; }
    public void setFenceRadiusMeters(double fenceRadiusMeters) { this.fenceRadiusMeters = fenceRadiusMeters; }

    public String getFencePolygonJson() { return fencePolygonJson; }
    public void setFencePolygonJson(String fencePolygonJson) { this.fencePolygonJson = fencePolygonJson; }

    public LocalDateTime getEventStartTime() { return eventStartTime; }
    public void setEventStartTime(LocalDateTime eventStartTime) { this.eventStartTime = eventStartTime; }

    public LocalDateTime getEventEndTime() { return eventEndTime; }
    public void setEventEndTime(LocalDateTime eventEndTime) { this.eventEndTime = eventEndTime; }

    public LocalDateTime getRegStartTime() { return regStartTime; }
    public void setRegStartTime(LocalDateTime regStartTime) { this.regStartTime = regStartTime; }

    public LocalDateTime getRegEndTime() { return regEndTime; }
    public void setRegEndTime(LocalDateTime regEndTime) { this.regEndTime = regEndTime; }

    public int getMaxCapacity() { return maxCapacity; }
    public void setMaxCapacity(int maxCapacity) { this.maxCapacity = maxCapacity; }

    public int getRegisteredCount() { return registeredCount; }
    public void setRegisteredCount(int registeredCount) { this.registeredCount = registeredCount; }

    public String getPosterUrl() { return posterUrl; }
    public void setPosterUrl(String posterUrl) { this.posterUrl = posterUrl; }

    public ActivityStatus getStatus() { return status; }
    public void setStatus(ActivityStatus status) { this.status = status; }

    public String getReviewRemark() { return reviewRemark; }
    public void setReviewRemark(String reviewRemark) { this.reviewRemark = reviewRemark; }

    public boolean isCheckinOpen() { return checkinOpen; }
    public void setCheckinOpen(boolean checkinOpen) { this.checkinOpen = checkinOpen; }

    public String getCheckinCode() { return checkinCode; }
    public void setCheckinCode(String checkinCode) { this.checkinCode = checkinCode; }

    public LocalDateTime getCheckinCodeExpiresAt() { return checkinCodeExpiresAt; }
    public void setCheckinCodeExpiresAt(LocalDateTime checkinCodeExpiresAt) { this.checkinCodeExpiresAt = checkinCodeExpiresAt; }

    public boolean isDynamicCheckinEnabled() { return dynamicCheckinEnabled; }
    public void setDynamicCheckinEnabled(boolean dynamicCheckinEnabled) { this.dynamicCheckinEnabled = dynamicCheckinEnabled; }

    public String getCheckinSecret() { return checkinSecret; }
    public void setCheckinSecret(String checkinSecret) { this.checkinSecret = checkinSecret; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
