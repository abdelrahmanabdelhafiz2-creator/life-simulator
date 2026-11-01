package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class ConflictDetectionService {

	private final ScheduleEventRepository scheduleRepository;
	private final LifeGoalRepository goalRepository;
	private final BudgetService budgetService;
	private final CurrentUserService currentUser;

	public ConflictDetectionService(ScheduleEventRepository scheduleRepository,
			LifeGoalRepository goalRepository, BudgetService budgetService,
			CurrentUserService currentUser) {
		this.scheduleRepository = scheduleRepository;
		this.goalRepository = goalRepository;
		this.budgetService = budgetService;
		this.currentUser = currentUser;
	}

	public List<ConflictResponse> detectConflicts(ConflictDetectionRequest request) {
		UUID userId = currentUser.requireUserId();
		
		// Get user's data
		List<ScheduleEvent> scheduleEvents = scheduleRepository.findByOwner_Id(userId);
		List<LifeGoal> goals = goalRepository.findByOwner_Id(userId);
		
		// Use request overrides if provided, otherwise calculate from user data
		Integer availableHours = request.availableWeeklyHours() != null ? request.availableWeeklyHours() : calculateAvailableHours(scheduleEvents);
		Integer requiredHours = request.goalRequiredHours() != null ? request.goalRequiredHours() : calculateGoalHours(goals);
		BigDecimal monthlyIncome = request.monthlyIncome() != null ? BigDecimal.valueOf(request.monthlyIncome()) : null;
		BigDecimal monthlyExpenses = request.monthlyExpenses() != null ? BigDecimal.valueOf(request.monthlyExpenses()) : null;
		BigDecimal savingsTarget = request.savingsTarget() != null ? BigDecimal.valueOf(request.savingsTarget()) : null;
		
		LocalDate analysisDate = request.analysisDate() != null ? request.analysisDate() : LocalDate.now();
		
		// If income/expense/savings not provided via request, get from user's actual data
		if (monthlyIncome == null || monthlyExpenses == null || savingsTarget == null) {
			BudgetSummaryResponse summary = budgetService.summary();
			if (monthlyIncome == null) monthlyIncome = summary.totalMonthlyIncome();
			if (monthlyExpenses == null) monthlyExpenses = summary.totalMonthlyExpenses();
			if (savingsTarget == null) {
				savingsTarget = budgetService.getUserSavingsTarget();
			}
		}
		
		List<ConflictResponse> conflicts = new ArrayList<>();
		
		// Check time deficit
		if (requiredHours > availableHours) {
			conflicts.add(new ConflictResponse(
					"time-deficit",
					"TIME_DEFICIT",
					"Weekly time deficit",
					"HIGH",
					"Your goals require " + requiredHours + " hours per week, but only " + availableHours + " hours are available.",
					List.of("goals", "schedule"),
					"Reduce goal hours, free commitment time, or extend target dates."
			));
		}
		
		// Check budget constraint
		BigDecimal monthlyBalance = monthlyIncome.subtract(monthlyExpenses);
		if (monthlyBalance.compareTo(savingsTarget) < 0) {
			conflicts.add(new ConflictResponse(
					"budget-constraint",
					"BUDGET_CONSTRAINT",
					"Budget constraint",
					"MEDIUM",
					"Your monthly balance is $" + monthlyBalance.setScale(2, RoundingMode.HALF_UP) + 
					", below the $" + savingsTarget.setScale(2, RoundingMode.HALF_UP) + " savings target.",
					List.of("income", "expenses", "savings"),
					"Reduce expenses, increase income, or adjust the savings target."
			));
		}
		
		// Check goal budget vs available balance
		BigDecimal totalGoalBudget = goals.stream()
				.filter(g -> "PLANNING".equals(g.getStatus()) || "IN_PROGRESS".equals(g.getStatus()))
				.map(goal -> goal.getEstimatedBudget())
				.reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
		
		if (totalGoalBudget.compareTo(monthlyBalance) > 0) {
			conflicts.add(new ConflictResponse(
					"goal-budget-exceeds-available",
					"GOAL_BUDGET_EXCEEDS_AVAILABLE",
					"Goal budget exceeds available funds",
					"MEDIUM",
					"Your active goals require $" + totalGoalBudget.setScale(2, RoundingMode.HALF_UP) + 
					", but the current monthly balance is only $" + monthlyBalance.setScale(2, RoundingMode.HALF_UP) + ".",
					List.of("goals", "budget"),
					"Prioritize goals, reduce estimated budgets, or improve monthly balance."
			));
		}
		
		// Check past deadlines
		LocalDate today = analysisDate;
		for (LifeGoal goal : goals) {
			if ("COMPLETED".equals(goal.getStatus())) continue;
			if (goal.getTargetDate() != null && goal.getTargetDate().isBefore(today)) {
				conflicts.add(new ConflictResponse(
						"past-deadline-" + goal.getId(),
						"PAST_DEADLINE",
						"Past goal deadline",
						"HIGH",
						"Goal \"" + goal.getTitle() + "\" has a target date in the past (" + 
						goal.getTargetDate() + ") and is not completed.",
						List.of("goal:" + goal.getId()),
						"Choose a new target date or mark the goal as complete."
				));
			}
		}
		
		// Check schedule overlaps
		List<ScheduleEvent> fixedEvents = scheduleEvents.stream()
				.filter(e -> "FIXED".equals(e.getEventType()))
				.sorted((a, b) -> a.getStartTime().compareTo(b.getStartTime()))
				.toList();
		
		for (int i = 0; i < fixedEvents.size(); i++) {
			ScheduleEvent a = fixedEvents.get(i);
			for (int j = i + 1; j < fixedEvents.size(); j++) {
				ScheduleEvent b = fixedEvents.get(j);
				if (a.getDayOfWeek().equals(b.getDayOfWeek()) && 
					doTimesOverlap(a.getStartTime(), a.getDurationMinutes(), 
					               b.getStartTime(), b.getDurationMinutes())) {
					conflicts.add(new ConflictResponse(
							"schedule-overlap-" + a.getId() + "-" + b.getId(),
							"SCHEDULE_OVERLAP",
							"Overlapping fixed commitments",
							"HIGH",
							"\"" + a.getTitle() + "\" overlaps with \"" + b.getTitle() + 
							"\" on " + DayOfWeek.of(a.getDayOfWeek() + 1) + ".",
							List.of("schedule:" + a.getId(), "schedule:" + b.getId()),
							"Move one commitment, change one to flexible, or adjust times."
					));
				}
			}
		}
		
		return conflicts;
	}
	
	private Integer calculateAvailableHours(List<ScheduleEvent> scheduleEvents) {
		// Calculate committed hours from schedule events
		int totalMinutes = scheduleEvents.stream()
				.mapToInt(e -> e.getDurationMinutes() != null ? e.getDurationMinutes() : 0)
				.sum();
		return totalMinutes / 60;
	}
	
	private Integer calculateGoalHours(List<LifeGoal> goals) {
		return goals.stream()
				.filter(g -> !"COMPLETED".equals(g.getStatus()))
				.mapToInt(g -> g.getRequiredWeeklyHours() != null ? 
						g.getRequiredWeeklyHours().intValue() : 0)
				.sum();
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