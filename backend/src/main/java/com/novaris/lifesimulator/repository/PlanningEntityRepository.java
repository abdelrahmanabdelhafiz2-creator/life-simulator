package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.PlanningEntity;

public interface PlanningEntityRepository extends JpaRepository<PlanningEntity, UUID> {

	List<PlanningEntity> findByOwnerUserIdOrderByNameAsc(UUID ownerUserId);

	Optional<PlanningEntity> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	boolean existsByOwnerUserIdAndName(UUID ownerUserId, String name);

	boolean existsByOwnerUserIdAndNameAndIdNot(UUID ownerUserId, String name, UUID id);

	long countByOwnerUserId(UUID ownerUserId);
}
