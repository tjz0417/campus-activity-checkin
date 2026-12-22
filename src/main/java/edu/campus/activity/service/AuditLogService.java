package edu.campus.activity.service;

import edu.campus.activity.model.SecurityAuditLog;
import edu.campus.activity.repository.SecurityAuditLogRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class AuditLogService {

    private final SecurityAuditLogRepository repository;

    public AuditLogService(SecurityAuditLogRepository repository) {
        this.repository = repository;
    }

    /**
     * Uses REQUIRES_NEW so security audit events persist even if the outer business transaction rolls back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String eventType, String severity, String username, String userRole,
                       String clientIp, String targetResource, String detail) {
        SecurityAuditLog log = new SecurityAuditLog();
        log.setEventType(eventType);
        log.setSeverity(severity);
        log.setUsername(username);
        log.setUserRole(userRole);
        log.setClientIp(clientIp);
        log.setTargetResource(targetResource);
        log.setDetail(detail != null && detail.length() > 500 ? detail.substring(0, 500) : detail);
        log.setCreatedAt(LocalDateTime.now());
        repository.save(log);
    }

    public List<SecurityAuditLog> latestLogs() {
        return repository.findTop100ByOrderByCreatedAtDesc();
    }
}
