package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.goal.GoalDependencyRequest;
import com.novaris.lifesimulator.dto.goal.GoalDependencyResponse;
import com.novaris.lifesimulator.dto.goal.GoalRequest;
import com.novaris.lifesimulator.dto.goal.GoalResponse;
import com.novaris.lifesimulator.dto.goal.MilestoneRequest;
import com.novaris.lifesimulator.dto.goal.MilestoneResponse;
import com.novaris.lifesimulator.entity.GoalDependency;
import com.novaris.lifesimulator.entity.GoalMilestone;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.GoalMilestoneRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class LifeGoalService {

	private static final List<String> PRIORITIES = List.of("HIGH", "MEDIUM", "LOW");
	private static final List<String> STATUSES = List.of("PLANNING", "IN_PROGRESS", "ON_HOLD", "COMPLETED");

	private final LifeGoalRepository repository;
	private final GoalMilestoneRepository milestoneRepository;
	private final GoalDependencyRepository dependencyRepository;
	private final UserRepository userRepository;
	private final CurrentUserService currentUser;

	public LifeGoalService(LifeGoalRepository repository, GoalMilestoneRepository milestoneRepository,
			GoalDependencyRepository dependencyRepository, UserRepository userRepository,
			CurrentUserService currentUser) {
		this.repository = repository;
		this.milestoneRepository = milestoneRepository;
		this.dependencyRepository = dependencyRepository;
		this.userRepository = userRepository;
		this.currentUser = currentUser;
	}

	@Transactional
	public GoalResponse create(GoalRequest request) {
		validateEnums(request);
		LifeGoal goal = new LifeGoal();
		goal.setOwner(currentUser.requireUser());
		apply(goal, request);
		return toResponse(repository.save(goal), List.of(), List.of());
	}

	@Transactional(readOnly = true)
	public List<GoalResponse> list(String status) {
		UUID userId = currentUser.requireUserId();
		List<LifeGoal> goals = status == null
				? repository.findByOwner_Id(userId)
				: repository.findByOwner_IdAndStatus(userId, status);
		if (goals.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = goals.stream().map(LifeGoal::getId).toList();
		Map<UUID, List<MilestoneResponse>> milestonesByGoal = milestoneRepository
				.findByGoal_IdInOrderBySortOrderAscCreatedAtAsc(ids).stream()
				.map(this::toMilestoneResponse)
				.collect(Collectors.groupingBy(MilestoneResponse::goalId));
		Map<UUID, List<GoalDependencyResponse>> dependenciesByGoal = dependencyRepository
				.findByGoalIdsWithTargets(ids).stream()
				.map(this::toDependencyResponse)
				.collect(Collectors.groupingBy(GoalDependencyResponse::goalId));
		return goals.stream()
				.map(goal -> toResponse(goal,
						milestonesByGoal.getOrDefault(goal.getId(), List.of()),
						dependenciesByGoal.getOrDefault(goal.getId(), List.of())))
				.toList();
	}

	@Transactional(readOnly = true)
	public GoalResponse get(UUID id) {
		LifeGoal goal = findOwned(id);
		return toSingleResponse(goal);
	}

	@Transactional
	public GoalResponse update(UUID id, GoalRequest request) {
		validateEnums(request);
		LifeGoal goal = findOwnedForUpdate(id);
		apply(goal, request);
		return toSingleResponse(repository.save(goal));
	}

	@Transactional
	public void delete(UUID id) {
		repository.delete(findOwned(id));
	}

	@Transactional(readOnly = true)
	public List<MilestoneResponse> listMilestones(UUID goalId) {
		findOwned(goalId);
		return milestoneRepository.findByGoal_IdOrderBySortOrderAscCreatedAtAsc(goalId).stream()
				.map(this::toMilestoneResponse)
				.toList();
	}

	@Transactional
	public MilestoneResponse createMilestone(UUID goalId, MilestoneRequest request) {
		LifeGoal goal = findOwnedForUpdate(goalId);
		GoalMilestone milestone = new GoalMilestone();
		milestone.setGoal(goal);
		applyMilestone(milestone, request);
		GoalMilestone saved = milestoneRepository.save(milestone);
		recalculateProgressFromMilestones(goal);
		return toMilestoneResponse(saved);
	}

	@Transactional
	public MilestoneResponse updateMilestone(UUID goalId, UUID milestoneId, MilestoneRequest request) {
		LifeGoal goal = findOwnedForUpdate(goalId);
		GoalMilestone milestone = findMilestone(goalId, milestoneId);
		applyMilestone(milestone, request);
		GoalMilestone saved = milestoneRepository.save(milestone);
		recalculateProgressFromMilestones(goal);
		return toMilestoneResponse(saved);
	}

	@Transactional
	public void deleteMilestone(UUID goalId, UUID milestoneId) {
		LifeGoal goal = findOwnedForUpdate(goalId);
		GoalMilestone milestone = findMilestone(goalId, milestoneId);
		milestoneRepository.delete(milestone);
		milestoneRepository.flush();
		recalculateProgressFromMilestones(goal);
	}

	@Transactional(readOnly = true)
	public List<GoalDependencyResponse> listDependencies(UUID goalId) {
		findOwned(goalId);
		return dependencyRepository.findByGoalIdWithTargets(goalId).stream()
				.map(this::toDependencyResponse)
				.toList();
	}

	@Transactional
	public GoalDependencyResponse addDependency(UUID goalId, GoalDependencyRequest request) {
		UUID userId = currentUser.requireUserId();
		// Serialize dependency-graph updates per user so concurrent calls cannot introduce a cycle.
		userRepository.findByIdForUpdate(userId)
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required."));
		if (goalId.equals(request.dependsOnGoalId())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_DEPENDENCY", "A goal cannot depend on itself.");
		}
		LifeGoal goal = findOwned(goalId);
		LifeGoal dependsOn = findOwned(request.dependsOnGoalId());
		if (dependencyRepository.existsByGoal_IdAndDependsOnGoal_Id(goalId, dependsOn.getId())) {
			throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_DEPENDENCY", "This dependency already exists.");
		}
		if (createsCycle(userId, goalId, dependsOn.getId())) {
			throw new ApiException(HttpStatus.CONFLICT, "CIRCULAR_DEPENDENCY",
					"Adding this dependency would create a circular goal dependency.");
		}
		GoalDependency dependency = new GoalDependency();
		dependency.setGoal(goal);
		dependency.setDependsOnGoal(dependsOn);
		return toDependencyResponse(dependencyRepository.save(dependency));
	}

	@Transactional
	public void removeDependency(UUID goalId, UUID dependencyId) {
		findOwned(goalId);
		GoalDependency dependency = dependencyRepository.findById(dependencyId)
				.filter(dep -> dep.getGoal().getId().equals(goalId))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DEPENDENCY_NOT_FOUND", "Goal dependency not found."));
		dependencyRepository.delete(dependency);
	}

	private boolean createsCycle(UUID ownerId, UUID goalId, UUID dependsOnGoalId) {
		// Edge goalId -> dependsOnGoalId creates a cycle iff goalId is reachable from dependsOnGoalId.
		Map<UUID, Set<UUID>> outgoing = new HashMap<>();
		for (GoalDependency dep : dependencyRepository.findAllByOwnerId(ownerId)) {
			outgoing.computeIfAbsent(dep.getGoal().getId(), ignored -> new HashSet<>())
					.add(dep.getDependsOnGoal().getId());
		}
		Deque<UUID> queue = new ArrayDeque<>();
		Set<UUID> visited = new HashSet<>();
		queue.add(dependsOnGoalId);
		visited.add(dependsOnGoalId);
		while (!queue.isEmpty()) {
			UUID current = queue.removeFirst();
			if (current.equals(goalId)) {
				return true;
			}
			for (UUID next : outgoing.getOrDefault(current, Set.of())) {
				if (visited.add(next)) {
					queue.addLast(next);
				}
			}
		}
		return false;
	}

	private void recalculateProgressFromMilestones(LifeGoal goal) {
		List<GoalMilestone> milestones = milestoneRepository.findByGoal_IdOrderBySortOrderAscCreatedAtAsc(goal.getId());
		if (milestones.isEmpty()) {
			return;
		}
		long completed = milestones.stream().filter(GoalMilestone::isCompleted).count();
		BigDecimal pct = BigDecimal.valueOf(completed * 100.0 / milestones.size()).setScale(2, RoundingMode.HALF_UP);
		goal.setProgressPercent(pct);
		if (completed == milestones.size()) {
			goal.setStatus("COMPLETED");
		} else if ("PLANNING".equals(goal.getStatus()) && completed > 0) {
			goal.setStatus("IN_PROGRESS");
		} else if ("COMPLETED".equals(goal.getStatus()) && completed < milestones.size()) {
			goal.setStatus("IN_PROGRESS");
		}
		repository.save(goal);
	}

	private GoalMilestone findMilestone(UUID goalId, UUID milestoneId) {
		return milestoneRepository.findById(milestoneId)
				.filter(m -> m.getGoal().getId().equals(goalId))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MILESTONE_NOT_FOUND", "Milestone not found."));
	}

	private LifeGoal findOwned(UUID id) {
		UUID userId = currentUser.requireUserId();
		return repository.findById(id)
				.filter(goal -> goal.getOwner().getId().equals(userId))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "GOAL_NOT_FOUND", "Goal not found."));
	}

	private LifeGoal findOwnedForUpdate(UUID id) {
		UUID userId = currentUser.requireUserId();
		return repository.findByIdForUpdate(id)
				.filter(goal -> goal.getOwner().getId().equals(userId))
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
		goal.setRequiredWeeklyHours(request.requiredWeeklyHours().setScale(2, RoundingMode.HALF_UP));
		goal.setEstimatedBudget(request.estimatedBudget().setScale(2, RoundingMode.HALF_UP));
		goal.setStatus(request.status());
		BigDecimal progress = "COMPLETED".equals(request.status())
				? new BigDecimal("100.00")
				: request.progressPercent().setScale(2, RoundingMode.HALF_UP);
		goal.setProgressPercent(progress);
	}

	private void applyMilestone(GoalMilestone milestone, MilestoneRequest request) {
		milestone.setTitle(request.title().trim());
		milestone.setTargetDate(request.targetDate());
		milestone.setCompleted(Boolean.TRUE.equals(request.completed()));
		milestone.setSortOrder(request.sortOrder() == null ? 0 : request.sortOrder());
	}

	private GoalResponse toSingleResponse(LifeGoal goal) {
		List<MilestoneResponse> milestones = milestoneRepository
				.findByGoal_IdOrderBySortOrderAscCreatedAtAsc(goal.getId()).stream()
				.map(this::toMilestoneResponse)
				.toList();
		List<GoalDependencyResponse> dependencies = dependencyRepository
				.findByGoalIdWithTargets(goal.getId()).stream()
				.map(this::toDependencyResponse)
				.toList();
		return toResponse(goal, milestones, dependencies);
	}

	private GoalResponse toResponse(LifeGoal goal, List<MilestoneResponse> milestones,
			List<GoalDependencyResponse> dependencies) {
		return new GoalResponse(goal.getId(), goal.getTitle(), goal.getDescription(), goal.getCategory(),
				goal.getPriority(), goal.getTargetDate(), goal.getRequiredWeeklyHours(), goal.getEstimatedBudget(),
				goal.getStatus(), goal.getProgressPercent(), milestones, dependencies, goal.getCreatedAt(),
				goal.getUpdatedAt());
	}

	private MilestoneResponse toMilestoneResponse(GoalMilestone m) {
		return new MilestoneResponse(m.getId(), m.getGoal().getId(), m.getTitle(), m.getTargetDate(), m.isCompleted(),
				m.getSortOrder(), m.getCreatedAt(), m.getUpdatedAt());
	}

	private GoalDependencyResponse toDependencyResponse(GoalDependency d) {
		LifeGoal target = d.getDependsOnGoal();
		return new GoalDependencyResponse(d.getId(), d.getGoal().getId(), target.getId(), target.getTitle(),
				target.getStatus(), target.getTargetDate(), d.getCreatedAt());
	}
}
