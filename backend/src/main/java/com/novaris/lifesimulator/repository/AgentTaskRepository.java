package com.novaris.lifesimulator.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.AgentTask;

public interface AgentTaskRepository extends JpaRepository<AgentTask, UUID> {

	Optional<AgentTask> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	Optional<AgentTask> findByConversationIdAndClientRequestIdAndOwnerUserId(UUID conversationId, UUID clientRequestId, UUID ownerUserId);

	Optional<AgentTask> findByUserMessageIdAndOwnerUserId(UUID userMessageId, UUID ownerUserId);

	List<AgentTask> findByConversationIdAndOwnerUserIdAndStatusInOrderByCreatedAtAsc(UUID conversationId, UUID ownerUserId, Collection<String> statuses);

	List<AgentTask> findByConversationIdAndOwnerUserIdOrderByCreatedAtDesc(UUID conversationId, UUID ownerUserId, Pageable page);

	/** Row lock: only one worker can claim, complete or fail a task at a time. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from AgentTask t where t.id = :id")
	Optional<AgentTask> findByIdForUpdate(@Param("id") UUID id);

	/** Tasks a worker should (re)start: queued ones, and claimed ones whose worker has gone (server restart, crash). */
	@Query("select t.id from AgentTask t where t.status = 'PENDING' or (t.status = 'PROCESSING' and (t.leaseUntil is null or t.leaseUntil < :now)) order by t.createdAt")
	List<UUID> findRecoverable(@Param("now") Instant now, Pageable page);
}
