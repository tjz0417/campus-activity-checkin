package edu.campus.activity.repository;

import edu.campus.activity.model.ActivityNotice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ActivityNoticeRepository extends JpaRepository<ActivityNotice, Long> {
    List<ActivityNotice> findByActivityIdOrderByCreatedAtDesc(Long activityId);
    List<ActivityNotice> findByActivityIdInOrderByCreatedAtDesc(List<Long> activityIds);
}
