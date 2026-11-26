package com.novaris.lifesimulator.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.LifeGoal;

public interface LifeGoalRepository extends JpaRepository<LifeGoal, UUID> {
	List<LifeGoal> findByOwner_IdAndStatus(UUID ownerId, String status);
	List<LifeGoal> findByOwner_Id(UUID ownerId);
	List<LifeGoal> findByOwner_IdAndTargetDate(UUID ownerId, LocalDate targetDate);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select g from LifeGoal g where g.id = :id")
	Optional<LifeGoal> findByIdForUpdate(@Param("id") UUID id);
}
