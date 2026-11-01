package com.novaris.lifesimulator.service;

import java.util.List;
import java.util.UUID;

import jakarta.transaction.Transactional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.goal.GoalRequest;
import com.novaris.lifesimulator.dto.goal.GoalResponse;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class LifeGoalService {

	private static final List<String> PRIORITIES = List.of("HIGH", "MEDIUM", "LOW");
	private static final List<String> STATUSES = List.of("PLANNING", "IN_PROGRESS", "ON_HOLD", "COMPLETED");

	private final LifeGoalRepository repository;
	private final CurrentUserService currentUser;

	public LifeGoalService(LifeGoalRepository repository, CurrentUserService currentUser) {
		this.repository = repository;
		this.currentUser = currentUser;
	}

	@Transactional
	public GoalResponse create(GoalRequest request) {
		validateEnums(request);
		LifeGoal goal = new LifeGoal();
		goal.setOwner(currentUser.requireUser());
		apply(goal, request);
		return toResponse(repository.save(goal));
	}

	public List<GoalResponse> list(String status) {
		UUID userId = currentUser.requireUserId();
		return (status == null ? repository.findByOwner_Id(userId) : repository.findByOwner_IdAndStatus(userId, status))
				.stream().map(this::toResponse).toList();
	}

	public GoalResponse get(UUID id) {
		return toResponse(findOwned(id));
	}

	@Transactional
	public GoalResponse update(UUID id, GoalRequest request) {
		validateEnums(request);
		LifeGoal goal = findOwned(id);
		apply(goal, request);
		return toResponse(repository.save(goal));
	}

	@Transactional
	public void delete(UUID id) {
		repository.delete(findOwned(id));
	}

	private LifeGoal findOwned(UUID id) {
		return repository.findById(id)
				.filter(goal -> goal.getOwner().getId().equals(currentUser.requireUserId()))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GOAL_NOT_FOUND", "Goal not found."));
	}

	private void validateEnums(GoalRequest request) {
		if (!PRIORITIES.contains(request.priority()) || !STATUSES.contains(request.status())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_GOAL_STATE", "Goal priority or status is invalid.");
		}
	}

	private void apply(LifeGoal goal, GoalRequest request) {
		goal.setTitle(request.title().trim());
		goal.setDescription(request.description());
		goal.setCategory(request.category().trim());
		goal.setPriority(request.priority());
		goal.setTargetDate(request.targetDate());
		goal.setRequiredWeeklyHours(request.requiredWeeklyHours());
		goal.setEstimatedBudget(request.estimatedBudget());
		goal.setStatus(request.status());
		goal.setProgressPercent(request.progressPercent());
	}

	private GoalResponse toResponse(LifeGoal goal) {
		return new GoalResponse(goal.getId(), goal.getTitle(), goal.getDescription(), goal.getCategory(),
				goal.getPriority(), goal.getTargetDate(), goal.getRequiredWeeklyHours(), goal.getEstimatedBudget(),
				goal.getStatus(), goal.getProgressPercent(), goal.getCreatedAt(), goal.getUpdatedAt());
	}
}
