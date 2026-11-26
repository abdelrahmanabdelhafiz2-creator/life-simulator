package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.AgentOperation;

public interface AgentOperationRepository extends JpaRepository<AgentOperation, UUID> {

	List<AgentOperation> findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(UUID conversationId, UUID ownerUserId);

	Optional<AgentOperation> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	/** Row lock so two concurrent confirmations of the same operation cannot both apply it. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select o from AgentOperation o where o.id = :id and o.ownerUserId = :ownerId")
	Optional<AgentOperation> findByIdAndOwnerUserIdForUpdate(@Param("id") UUID id, @Param("ownerId") UUID ownerId);
}
