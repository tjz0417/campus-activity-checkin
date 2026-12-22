package edu.campus.activity.repository;

import edu.campus.activity.model.ActivityCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ActivityCategoryRepository extends JpaRepository<ActivityCategory, Long> {
    boolean existsByName(String name);
    List<ActivityCategory> findByEnabledTrueOrderByIdAsc();
    List<ActivityCategory> findAllByOrderByIdAsc();
}
