package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.DecisionInputConflict;

public interface DecisionInputConflictRepository extends JpaRepository<DecisionInputConflict, UUID> {

	List<DecisionInputConflict> findByDecisionInputIdAndOwnerUserIdAndStatusOrderByCreatedAtAsc(UUID decisionInputId, UUID ownerUserId, String status);

	Optional<DecisionInputConflict> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	Optional<DecisionInputConflict> findFirstByDecisionInputIdAndFieldKeyAndItemIdAndStatus(UUID decisionInputId, String fieldKey, UUID itemId, String status);

	Optional<DecisionInputConflict> findFirstByDecisionInputIdAndFieldKeyAndItemIdIsNullAndStatus(UUID decisionInputId, String fieldKey, String status);
}
