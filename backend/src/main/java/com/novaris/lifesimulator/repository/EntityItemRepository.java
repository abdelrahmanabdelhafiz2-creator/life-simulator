package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.EntityItem;

public interface EntityItemRepository extends JpaRepository<EntityItem, UUID> {

	List<EntityItem> findByEntityIdAndOwnerUserIdOrderByKindAscNameAsc(UUID entityId, UUID ownerUserId);

	Optional<EntityItem> findByIdAndEntityIdAndOwnerUserId(UUID id, UUID entityId, UUID ownerUserId);

	Optional<EntityItem> findByEntityIdAndOwnerUserIdAndKindAndName(UUID entityId, UUID ownerUserId, String kind, String name);

	long countByEntityIdAndOwnerUserId(UUID entityId, UUID ownerUserId);
}
