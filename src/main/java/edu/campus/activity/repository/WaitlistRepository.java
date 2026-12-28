package edu.campus.activity.repository;

import edu.campus.activity.model.WaitlistEntry;
import edu.campus.activity.model.WaitlistStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface WaitlistRepository extends JpaRepository<WaitlistEntry, Long> {
    Optional<WaitlistEntry> findByActivityIdAndStudentId(Long activityId, Long studentId);
    List<WaitlistEntry> findByActivityIdAndStatusOrderByCreatedAtAsc(Long activityId, WaitlistStatus status);
    List<WaitlistEntry> findByStudentIdOrderByCreatedAtDesc(Long studentId);
    long countByActivityIdAndStatus(Long activityId, WaitlistStatus status);
    void deleteByActivityId(Long activityId);
}
