package edu.campus.activity.repository;

import edu.campus.activity.model.Activity;
import edu.campus.activity.model.ActivityStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface ActivityRepository extends JpaRepository<Activity, Long> {
    List<Activity> findByOrganizerIdOrderByCreatedAtDesc(Long organizerId);
    List<Activity> findByStatusOrderByEventStartTimeAsc(ActivityStatus status);
    List<Activity> findAllByOrderByCreatedAtDesc();

    /**
     * Atomic conditional seat increment to guarantee zero overselling under high concurrency.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Activity a SET a.registeredCount = a.registeredCount + 1, a.updatedAt = :now " +
           "WHERE a.id = :id AND a.status = 'APPROVED' AND a.registeredCount < a.maxCapacity")
    int incrementRegisteredCountIfAvailable(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * Atomic seat decrement upon cancellation.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Activity a SET a.registeredCount = a.registeredCount - 1, a.updatedAt = :now " +
           "WHERE a.id = :id AND a.registeredCount > 0")
    int decrementRegisteredCount(@Param("id") Long id, @Param("now") LocalDateTime now);

    /**
     * Direct count sync used in lab reset / unsafe V1 baseline simulation.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Activity a SET a.registeredCount = :count, a.updatedAt = :now WHERE a.id = :id")
    int updateRegisteredCountDirect(@Param("id") Long id, @Param("count") int count, @Param("now") LocalDateTime now);
}
