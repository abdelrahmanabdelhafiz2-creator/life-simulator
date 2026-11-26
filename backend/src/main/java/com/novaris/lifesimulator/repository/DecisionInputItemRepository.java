package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.DecisionInputItem;

public interface DecisionInputItemRepository extends JpaRepository<DecisionInputItem, UUID> {

	List<DecisionInputItem> findByDecisionInputIdAndOwnerUserIdOrderByKindAscNameAsc(UUID decisionInputId, UUID ownerUserId);

	Optional<DecisionInputItem> findByIdAndDecisionInputIdAndOwnerUserId(UUID id, UUID decisionInputId, UUID ownerUserId);

	Optional<DecisionInputItem> findByDecisionInputIdAndKindAndNameIgnoreCase(UUID decisionInputId, String kind, String name);

	long countByDecisionInputId(UUID decisionInputId);
}
