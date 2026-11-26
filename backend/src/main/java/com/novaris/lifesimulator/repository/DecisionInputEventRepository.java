package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.DecisionInputEvent;

public interface DecisionInputEventRepository extends JpaRepository<DecisionInputEvent, UUID> {

	List<DecisionInputEvent> findByDecisionInputIdAndOwnerUserIdOrderByCreatedAtDesc(UUID decisionInputId, UUID ownerUserId, Pageable page);
}
