package edu.campus.activity.repository;

import edu.campus.activity.model.ActivityReview;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ActivityReviewRepository extends JpaRepository<ActivityReview, Long> {
    List<ActivityReview> findByActivityIdOrderByCreatedAtDesc(Long activityId);
    Optional<ActivityReview> findByActivityIdAndStudentId(Long activityId, Long studentId);
    boolean existsByActivityIdAndStudentId(Long activityId, Long studentId);
}
