package com.novaris.lifesimulator.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.ExtractionRun;

public interface ExtractionRunRepository extends JpaRepository<ExtractionRun, UUID> {

	Optional<ExtractionRun> findByMessageIdAndOwnerUserId(UUID messageId, UUID ownerUserId);

	List<ExtractionRun> findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(UUID conversationId, UUID ownerUserId);

	List<ExtractionRun> findByConversationIdAndOwnerUserIdAndStatusInOrderByCreatedAtAsc(UUID conversationId, UUID ownerUserId, Collection<String> statuses);

	/** Row lock so two concurrent retries of the same extraction cannot both apply it. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select r from ExtractionRun r where r.id = :id and r.ownerUserId = :ownerId")
	Optional<ExtractionRun> findByIdAndOwnerUserIdForUpdate(@Param("id") UUID id, @Param("ownerId") UUID ownerId);
}
