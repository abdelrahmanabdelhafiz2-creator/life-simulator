package com.novaris.lifesimulator.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.DecisionRecord;

public interface DecisionRecordRepository extends JpaRepository<DecisionRecord, UUID> {

	List<DecisionRecord> findByOwnerUserIdOrderByUpdatedAtDesc(UUID ownerUserId, Pageable pageable);

	Optional<DecisionRecord> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select d from DecisionRecord d where d.id = :id and d.ownerUserId = :ownerId")
	Optional<DecisionRecord> findByIdAndOwnerUserIdForUpdate(@Param("id") UUID id, @Param("ownerId") UUID ownerId);

	long countByOwnerUserId(UUID ownerUserId);
}
