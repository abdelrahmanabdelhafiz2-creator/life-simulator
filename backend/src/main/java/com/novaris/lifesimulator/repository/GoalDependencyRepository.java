package com.novaris.lifesimulator.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.novaris.lifesimulator.entity.GoalDependency;

public interface GoalDependencyRepository extends JpaRepository<GoalDependency, UUID> {
	@Query("select d from GoalDependency d join fetch d.goal join fetch d.dependsOnGoal where d.goal.id = :goalId order by d.createdAt asc")
	List<GoalDependency> findByGoalIdWithTargets(@Param("goalId") UUID goalId);

	@Query("select d from GoalDependency d join fetch d.goal join fetch d.dependsOnGoal where d.goal.id in :goalIds order by d.createdAt asc")
	List<GoalDependency> findByGoalIdsWithTargets(@Param("goalIds") Collection<UUID> goalIds);

	@Query("select d from GoalDependency d join fetch d.goal join fetch d.dependsOnGoal where d.goal.owner.id = :ownerId")
	List<GoalDependency> findAllByOwnerId(@Param("ownerId") UUID ownerId);

	Optional<GoalDependency> findByGoal_IdAndDependsOnGoal_Id(UUID goalId, UUID dependsOnGoalId);

	boolean existsByGoal_IdAndDependsOnGoal_Id(UUID goalId, UUID dependsOnGoalId);
}

