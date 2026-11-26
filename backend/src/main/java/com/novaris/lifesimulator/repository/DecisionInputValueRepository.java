package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.DecisionInputValue;

public interface DecisionInputValueRepository extends JpaRepository<DecisionInputValue, UUID> {

	List<DecisionInputValue> findByDecisionInputIdAndOwnerUserId(UUID decisionInputId, UUID ownerUserId);

	Optional<DecisionInputValue> findByDecisionInputIdAndItemIdIsNullAndFieldKey(UUID decisionInputId, String fieldKey);

	Optional<DecisionInputValue> findByDecisionInputIdAndItemIdAndFieldKey(UUID decisionInputId, UUID itemId, String fieldKey);

	void deleteByItemId(UUID itemId);
}
