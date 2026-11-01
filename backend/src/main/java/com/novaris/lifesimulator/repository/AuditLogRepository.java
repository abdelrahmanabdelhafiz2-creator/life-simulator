package com.novaris.lifesimulator.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.AuditLog;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

	List<AuditLog> findByUser_IdAndCreatedAtAfterOrderByCreatedAtDesc(UUID userId, Instant createdAfter);
}
