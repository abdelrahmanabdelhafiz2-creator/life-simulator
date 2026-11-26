package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.AnalysisRun;

public interface AnalysisRunRepository extends JpaRepository<AnalysisRun, UUID> {

	Optional<AnalysisRun> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	Optional<AnalysisRun> findByOwnerUserIdAndClientRequestId(UUID ownerUserId, UUID clientRequestId);

	List<AnalysisRun> findByOwnerUserIdOrderByCreatedAtDesc(UUID ownerUserId, Pageable pageable);

	List<AnalysisRun> findByDecisionIdAndOwnerUserIdOrderByVersionAsc(UUID decisionId, UUID ownerUserId);

	@Query("select coalesce(max(r.version), 0) from AnalysisRun r where r.decisionId = :decisionId")
	int maxVersion(@Param("decisionId") UUID decisionId);

	@Query("select r.decisionId, count(r) from AnalysisRun r where r.ownerUserId = :owner and r.decisionId in :ids group by r.decisionId")
	List<Object[]> countByDecision(@Param("owner") UUID owner, @Param("ids") java.util.Collection<UUID> ids);
}
