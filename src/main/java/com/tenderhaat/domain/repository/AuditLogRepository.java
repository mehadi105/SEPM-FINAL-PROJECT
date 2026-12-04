package com.tenderhaat.domain.repository;

import com.tenderhaat.domain.model.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
    List<AuditLog> findByEntityTypeAndEntityIdOrderByCreatedAtDesc(String entityType, String entityId);

    List<AuditLog> findByEntityTypeAndEntityIdOrderByIdDesc(String entityType, String entityId);

    List<AuditLog> findByActorUserIdOrderByCreatedAtDesc(Long actorUserId);
}
