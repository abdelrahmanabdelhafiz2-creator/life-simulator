package com.novaris.lifesimulator.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.DecisionInput;

public interface DecisionInputRepository extends JpaRepository<DecisionInput, UUID> {

	Optional<DecisionInput> findByConversationIdAndOwnerUserId(UUID conversationId, UUID ownerUserId);

	Optional<DecisionInput> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	/** The write lock that serialises every change to one sheet (manual edits, extraction results, conflict resolution). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select d from DecisionInput d where d.id = :id and d.ownerUserId = :ownerId")
	Optional<DecisionInput> findByIdAndOwnerUserIdForUpdate(@Param("id") UUID id, @Param("ownerId") UUID ownerId);
}
