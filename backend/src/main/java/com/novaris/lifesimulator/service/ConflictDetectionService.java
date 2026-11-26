package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.entity.GoalDependency;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.PlanningCalculator.Inputs;
import com.novaris.lifesimulator.service.PlanningCalculator.Snapshot;

/**
 * Owns the seven conflict rules. All hour and money figures come from {@link PlanningCalculator} (time) and
 * {@link BudgetService} (money) as exact decimals and are compared with {@code compareTo} at scale 2.
 */
@Service
public class ConflictDetectionService {

	private static final String[] DAY_NAMES = {
			"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"
	};

	private final ScheduleEventRepository scheduleRepository;
	private final LifeGoalRepository goalRepository;
	private final GoalDependencyRepository dependencyRepository;
	private final BudgetService budgetService;
	private final CurrentUserService currentUser;
	private final ExecutorService analysisExecutor;

	public ConflictDetectionService(ScheduleEventRepository scheduleRepository,
			LifeGoalRepository goalRepository, GoalDependencyRepository dependencyRepository,
			BudgetService budgetService, CurrentUserService currentUser,
			@Qualifier("analysisExecutorService") ExecutorService analysisExecutor) {
		this.scheduleRepository = scheduleRepository;
		this.goalRepository = goalRepository;
		this.dependencyRepository = dependencyRepository;
		this.budgetService = budgetService;
		this.currentUser = currentUser;
		this.analysisExecutor = analysisExecutor;
	}

	/**
	 * Detects conflicts for the authenticated user. Non-null fields of {@code request} override the stored
	 * plan for this call only; with a null request the stored plan is analysed as is.
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public List<ConflictResponse> detectConflicts(ConflictDetectionRequest request) {
		Snapshot snapshot = loadSnapshot();
		Inputs inputs = snapshot.baselineInputs();
		LocalDate analysisDate = LocalDate.now();
		if (request != null) {
			inputs = inputs.withOverrides(request.availableWeeklyHours(), request.goalRequiredHours(),
					request.monthlyIncome(), request.monthlyExpenses(), request.savingsTarget());
			if (request.analysisDate() != null) {
				analysisDate = request.analysisDate();
			}
		}
		return detect(snapshot, inputs, analysisDate);
	}

	/**
	 * Reads everything the rules need once, for the authenticated user only. Callers that evaluate several
	 * variants of the same plan (baseline and scenario) must reuse one snapshot.
	 *
	 * <p>The snapshot is several SQL reads. REPEATABLE_READ makes them see one database snapshot, so a write that
	 * commits between two reads cannot produce a plan that mixes two states. (A transaction that is already running
	 * keeps its own isolation, so every outermost caller declares it as well; see {@code WhatIfScenarioService}.)
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Snapshot loadSnapshot() {
		UUID userId = currentUser.requireUserId();
		List<ScheduleEvent> events = scheduleRepository.findByOwner_Id(userId);
		List<LifeGoal> goals = goalRepository.findByOwner_Id(userId);
		List<GoalDependency> dependencies = dependencyRepository.findAllByOwnerId(userId);
		BigDecimal capacity = budgetService.getUserWeeklyCapacityHours();
		BudgetSummaryResponse summary = budgetService.summary();
		BigDecimal savingsTarget = budgetService.getUserSavingsTarget();
		return new Snapshot(events, goals, dependencies, capacity,
				summary.totalMonthlyIncome(), summary.totalMonthlyExpenses(), savingsTarget);
	}

	/** Runs the rules over an in-memory snapshot with the given (possibly overridden) inputs. */
	public List<ConflictResponse> detect(Snapshot snapshot, Inputs inputs, LocalDate analysisDate) {
		List<LifeGoal> goals = snapshot.goals();
		List<GoalDependency> dependencies = snapshot.dependencies();
		List<ScheduleEvent> scheduleEvents = snapshot.events();

		// Independent rule groups run in parallel over the immutable in-memory snapshot after JPA reads finish.
		CompletableFuture<List<ConflictResponse>> timeAndPriorityFuture = CompletableFuture.supplyAsync(
				() -> evaluateTimeAndPriorityRules(inputs.availableWeeklyHours(), inputs.requiredGoalHours(), goals, analysisDate),
				analysisExecutor);
		CompletableFuture<List<ConflictResponse>> budgetFuture = CompletableFuture.supplyAsync(
				() -> evaluateBudgetRules(inputs.monthlyIncome(), inputs.monthlyExpenses(), inputs.savingsTarget(), goals),
				analysisExecutor);
		CompletableFuture<List<ConflictResponse>> deadlineAndDependencyFuture = CompletableFuture.supplyAsync(
				() -> evaluateDeadlineAndDependencyRules(goals, dependencies, analysisDate), analysisExecutor);
		CompletableFuture<List<ConflictResponse>> scheduleFuture = CompletableFuture.supplyAsync(
				() -> evaluateScheduleRules(scheduleEvents), analysisExecutor);

		CompletableFuture.allOf(timeAndPriorityFuture, budgetFuture, deadlineAndDependencyFuture, scheduleFuture)
				.orTimeout(5, TimeUnit.SECONDS)
				.join();

		List<ConflictResponse> conflicts = new ArrayList<>();
		conflicts.addAll(timeAndPriorityFuture.join());
		conflicts.addAll(budgetFuture.join());
		conflicts.addAll(deadlineAndDependencyFuture.join());
		conflicts.addAll(scheduleFuture.join());
		return conflicts;
	}

	private List<ConflictResponse> evaluateTimeAndPriorityRules(BigDecimal availableHours, BigDecimal requiredHours,
			List<LifeGoal> goals, LocalDate analysisDate) {
		List<ConflictResponse> out = new ArrayList<>();
		if (PlanningCalculator.isTimeDeficit(availableHours, requiredHours)) {
			out.add(new ConflictResponse(
					"time-deficit",
					"TIME_DEFICIT",
					"Weekly time deficit",
					"HIGH",
					"Your goals require " + PlanningCalculator.formatHours(requiredHours)
							+ " hours per week, but only " + PlanningCalculator.formatHours(availableHours) + " hours are available.",
					List.of("goals", "schedule"),
					List.of("Every week"),
					"Reduce goal hours, free commitment time, or extend target dates."));
		}
		List<LifeGoal> highPriorityActive = goals.stream()
				.filter(PlanningCalculator::isActiveHighPriorityGoal)
				.toList();
		BigDecimal highHours = PlanningCalculator.highPriorityRequiredHours(goals);
		if (highPriorityActive.size() >= 2 && PlanningCalculator.isTimeDeficit(availableHours, highHours)) {
			List<String> items = highPriorityActive.stream().map(g -> "goal:" + g.getId()).toList();
			List<String> dates = highPriorityActive.stream()
					.filter(g -> g.getTargetDate() != null)
					.map(g -> g.getTitle() + ": " + g.getTargetDate())
					.toList();
			out.add(new ConflictResponse(
					"competing-priorities",
					"COMPETING_PRIORITIES",
					"Competing high-priority goals",
					"MEDIUM",
					highPriorityActive.size() + " high-priority goals alone require " + PlanningCalculator.formatHours(highHours)
							+ " hours per week, exceeding your " + PlanningCalculator.formatHours(availableHours) + " available hours.",
					items,
					dates.isEmpty() ? List.of(analysisDate.toString()) : dates,
					"Lower the priority of one goal, reduce its weekly hours, or stagger target dates."));
		}
		return out;
	}

	private List<ConflictResponse> evaluateBudgetRules(BigDecimal monthlyIncome, BigDecimal monthlyExpenses,
			BigDecimal savingsTarget, List<LifeGoal> goals) {
		List<ConflictResponse> out = new ArrayList<>();
		BigDecimal monthlyBalance = PlanningCalculator.monthlyBalance(monthlyIncome, monthlyExpenses);
		if (PlanningCalculator.isBudgetConstraint(monthlyBalance, savingsTarget)) {
			out.add(new ConflictResponse(
					"budget-constraint",
					"BUDGET_CONSTRAINT",
					"Budget constraint",
					"MEDIUM",
					"Your monthly balance is " + PlanningCalculator.formatMoney(monthlyBalance)
							+ ", below the " + PlanningCalculator.formatMoney(savingsTarget) + " savings target.",
					List.of("income", "expenses", "savings"),
					List.of("Every month"),
					"Reduce expenses, increase income, or adjust the savings target."));
		}
		BigDecimal totalGoalBudget = PlanningCalculator.activeGoalBudget(goals);
		if (PlanningCalculator.goalBudgetExceedsBalance(totalGoalBudget, monthlyBalance)) {
			out.add(new ConflictResponse(
					"goal-budget-exceeds-available",
					"GOAL_BUDGET_EXCEEDS_AVAILABLE",
					"Goal budget exceeds available funds",
					"MEDIUM",
					"Your active goals require " + PlanningCalculator.formatMoney(totalGoalBudget)
							+ ", but the current monthly balance is only " + PlanningCalculator.formatMoney(monthlyBalance) + ".",
					List.of("goals", "budget"),
					List.of("Every month"),
					"Prioritize goals, reduce estimated budgets, or improve monthly balance."));
		}
		return out;
	}

	private List<ConflictResponse> evaluateDeadlineAndDependencyRules(List<LifeGoal> goals,
			List<GoalDependency> dependencies, LocalDate today) {
		List<ConflictResponse> out = new ArrayList<>();
		for (LifeGoal goal : goals) {
			if ("COMPLETED".equals(goal.getStatus())) continue;
			if (goal.getTargetDate() != null && goal.getTargetDate().isBefore(today)) {
				out.add(new ConflictResponse(
						"past-deadline-" + goal.getId(),
						"PAST_DEADLINE",
						"Past goal deadline",
						"HIGH",
						"Goal \"" + goal.getTitle() + "\" has a target date in the past ("
								+ goal.getTargetDate() + ") and is not completed.",
						List.of("goal:" + goal.getId()),
						List.of(goal.getTargetDate().toString()),
						"Choose a new target date or mark the goal as complete."));
			}
		}
		for (GoalDependency dep : dependencies) {
			LifeGoal goal = dep.getGoal();
			LifeGoal prerequisite = dep.getDependsOnGoal();
			if ("COMPLETED".equals(goal.getStatus()) || "COMPLETED".equals(prerequisite.getStatus())) {
				continue;
			}
			boolean dateOrderInverted = goal.getTargetDate() != null && prerequisite.getTargetDate() != null
					&& goal.getTargetDate().isBefore(prerequisite.getTargetDate());
			boolean activeWhileBlocked = "IN_PROGRESS".equals(goal.getStatus()) || dateOrderInverted;
			if (activeWhileBlocked) {
				String reason = dateOrderInverted
						? "Goal \"" + goal.getTitle() + "\" is due on " + goal.getTargetDate()
								+ ", before its prerequisite \"" + prerequisite.getTitle() + "\" ("
								+ prerequisite.getTargetDate() + ")."
						: "Goal \"" + goal.getTitle() + "\" is in progress while its prerequisite \""
								+ prerequisite.getTitle() + "\" is still " + prerequisite.getStatus() + ".";
				List<String> dates = new ArrayList<>();
				if (goal.getTargetDate() != null) dates.add(goal.getTitle() + ": " + goal.getTargetDate());
				if (prerequisite.getTargetDate() != null) dates.add(prerequisite.getTitle() + ": " + prerequisite.getTargetDate());
				out.add(new ConflictResponse(
						"goal-dependency-" + dep.getId(),
						"GOAL_DEPENDENCY",
						"Blocked goal dependency",
						dateOrderInverted ? "HIGH" : "MEDIUM",
						reason,
						List.of("goal:" + goal.getId(), "goal:" + prerequisite.getId()),
						dates,
						"Complete the prerequisite goal first, move this goal to Planning/On hold, or adjust target dates."));
			}
		}
		return out;
	}

	private List<ConflictResponse> evaluateScheduleRules(List<ScheduleEvent> scheduleEvents) {
		List<ConflictResponse> out = new ArrayList<>();
		List<ScheduleEvent> fixedEvents = scheduleEvents.stream()
				.filter(e -> "FIXED".equals(e.getEventType()) && !"CANCELLED".equals(e.getStatus()))
				.sorted((a, b) -> a.getStartTime().compareTo(b.getStartTime()))
				.toList();
		for (int i = 0; i < fixedEvents.size(); i++) {
			ScheduleEvent a = fixedEvents.get(i);
			for (int j = i + 1; j < fixedEvents.size(); j++) {
				ScheduleEvent b = fixedEvents.get(j);
				if (a.getDayOfWeek().equals(b.getDayOfWeek())
						&& doTimesOverlap(a.getStartTime(), a.getDurationMinutes(), b.getStartTime(), b.getDurationMinutes())) {
					String dayName = DAY_NAMES[Math.max(0, Math.min(6, a.getDayOfWeek()))];
					out.add(new ConflictResponse(
							"schedule-overlap-" + a.getId() + "-" + b.getId(),
							"SCHEDULE_OVERLAP",
							"Overlapping fixed commitments",
							"HIGH",
							"\"" + a.getTitle() + "\" overlaps with \"" + b.getTitle() + "\" on " + dayName + ".",
							List.of("schedule:" + a.getId(), "schedule:" + b.getId()),
							List.of(dayName + " " + a.getStartTime() + " / " + b.getStartTime()),
							"Move one commitment, change one to flexible, or adjust times."));
				}
			}
		}
		return out;
	}

	private boolean doTimesOverlap(LocalTime startA, int durationA, LocalTime startB, int durationB) {
		int endA = timeToMinutes(startA) + durationA;
		int endB = timeToMinutes(startB) + durationB;
		return timeToMinutes(startA) < endB && timeToMinutes(startB) < endA;
	}

	private int timeToMinutes(LocalTime time) {
		return time.getHour() * 60 + time.getMinute();
	}
}
