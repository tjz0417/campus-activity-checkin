package edu.campus.activity.repository;

import edu.campus.activity.model.Role;
import edu.campus.activity.model.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);
    boolean existsByUsername(String username);
    List<User> findByRoleOrderByIdAsc(Role role);
    List<User> findAllByOrderByIdDesc();
}
