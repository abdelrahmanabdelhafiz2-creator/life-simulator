package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.WhatIfScenario;

public interface WhatIfScenarioRepository extends JpaRepository<WhatIfScenario, UUID> {
	@EntityGraph(attributePaths = "modifications")
	List<WhatIfScenario> findByOwner_IdOrderByUpdatedAtDesc(UUID ownerId);

	@EntityGraph(attributePaths = "modifications")
	Optional<WhatIfScenario> findWithModificationsById(UUID id);

	/**
	 * Row lock for writers. Deliberately without the modifications fetch join: PostgreSQL cannot apply
	 * {@code FOR UPDATE} to the nullable side of an outer join. Serializes concurrent edits of one scenario.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select s from WhatIfScenario s where s.id = :id and s.owner.id = :ownerId")
	Optional<WhatIfScenario> findByIdAndOwnerIdForUpdate(@Param("id") UUID id, @Param("ownerId") UUID ownerId);

	boolean existsByOwner_IdAndName(UUID ownerId, String name);

	boolean existsByOwner_IdAndNameAndIdNot(UUID ownerId, String name, UUID id);
}
