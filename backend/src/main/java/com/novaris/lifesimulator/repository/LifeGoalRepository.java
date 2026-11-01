package com.novaris.lifesimulator.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.LifeGoal;

public interface LifeGoalRepository extends JpaRepository<LifeGoal, UUID> {

	List<LifeGoal> findByOwner_IdAndStatus(UUID ownerId, String status);

	List<LifeGoal> findByOwner_Id(UUID ownerId);

	List<LifeGoal> findByOwner_IdAndTargetDate(UUID ownerId, LocalDate targetDate);
}
