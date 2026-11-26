package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.AgentMessage;

public interface AgentMessageRepository extends JpaRepository<AgentMessage, UUID> {

	List<AgentMessage> findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(UUID conversationId, UUID ownerUserId);

	/** Newest first; callers reverse it. Used to take only the recent tail of a long conversation. */
	List<AgentMessage> findByConversationIdAndOwnerUserIdOrderByCreatedAtDesc(UUID conversationId, UUID ownerUserId, Pageable pageable);

	long countByConversationIdAndOwnerUserId(UUID conversationId, UUID ownerUserId);
}
