package edu.campus.activity.repository;

import edu.campus.activity.model.Registration;
import edu.campus.activity.model.RegistrationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface RegistrationRepository extends JpaRepository<Registration, Long> {
    Optional<Registration> findByActivityIdAndStudentId(Long activityId, Long studentId);
    List<Registration> findByActivityIdAndStatusOrderByRegisteredAtAsc(Long activityId, RegistrationStatus status);
    List<Registration> findByActivityIdOrderByRegisteredAtDesc(Long activityId);
    List<Registration> findByStudentIdOrderByRegisteredAtDesc(Long studentId);
    long countByActivityIdAndStatus(Long activityId, RegistrationStatus status);
    long countByActivityIdAndStatusAndCheckedInTrue(Long activityId, RegistrationStatus status);
    long countByStatus(RegistrationStatus status);
    long countByStatusAndCheckedInTrue(RegistrationStatus status);
    void deleteByActivityId(Long activityId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Registration r SET r.status = 'CANCELLED', r.cancelledAt = :now " +
           "WHERE r.activityId = :activityId AND r.studentId = :studentId AND r.status = 'REGISTERED' AND r.checkedIn = false")
    int cancelActiveRegistration(@Param("activityId") Long activityId,
                                 @Param("studentId") Long studentId,
                                 @Param("now") LocalDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Registration r SET r.checkedIn = true, r.checkinTime = :now, " +
           "r.checkinLat = :lat, r.checkinLng = :lng, r.checkinDistanceMeters = :dist, " +
           "r.checkinDeviceId = :deviceId " +
           "WHERE r.activityId = :activityId AND r.studentId = :studentId " +
           "AND r.status = 'REGISTERED' AND r.checkedIn = false")
    int markCheckedInAtomically(@Param("activityId") Long activityId,
                                @Param("studentId") Long studentId,
                                @Param("now") LocalDateTime now,
                                @Param("lat") double lat,
                                @Param("lng") double lng,
                                @Param("dist") double dist,
                                @Param("deviceId") String deviceId);

    long countByActivityIdAndCheckedInTrueAndCheckinDeviceIdAndStudentIdNot(Long activityId, String checkinDeviceId, Long studentId);
}
