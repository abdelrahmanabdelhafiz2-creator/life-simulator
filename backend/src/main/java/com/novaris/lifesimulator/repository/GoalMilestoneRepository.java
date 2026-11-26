package com.novaris.lifesimulator.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.novaris.lifesimulator.entity.GoalMilestone;

public interface GoalMilestoneRepository extends JpaRepository<GoalMilestone, UUID> {
	List<GoalMilestone> findByGoal_IdOrderBySortOrderAscCreatedAtAsc(UUID goalId);
	List<GoalMilestone> findByGoal_IdInOrderBySortOrderAscCreatedAtAsc(Collection<UUID> goalIds);
}

