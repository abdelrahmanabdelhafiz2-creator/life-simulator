package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.DecisionOutcome;

public interface DecisionOutcomeRepository extends JpaRepository<DecisionOutcome, UUID> {

	List<DecisionOutcome> findByDecisionIdAndOwnerUserIdOrderByRecordedAtAsc(UUID decisionId, UUID ownerUserId);

	List<DecisionOutcome> findByOwnerUserId(UUID ownerUserId);

	@org.springframework.data.jpa.repository.Query("select o.decisionId, count(o) from DecisionOutcome o where o.ownerUserId = :owner and o.decisionId in :ids group by o.decisionId")
	List<Object[]> countByDecision(@org.springframework.data.repository.query.Param("owner") UUID owner, @org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);
}
