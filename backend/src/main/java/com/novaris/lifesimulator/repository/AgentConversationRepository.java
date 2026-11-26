package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.AgentConversation;

public interface AgentConversationRepository extends JpaRepository<AgentConversation, UUID> {

	List<AgentConversation> findByOwnerUserIdOrderByUpdatedAtDesc(UUID ownerUserId, Pageable pageable);

	Optional<AgentConversation> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	long countByOwnerUserId(UUID ownerUserId);
}
