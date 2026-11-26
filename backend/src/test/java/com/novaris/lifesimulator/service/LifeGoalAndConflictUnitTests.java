package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.goal.GoalDependencyRequest;
import com.novaris.lifesimulator.entity.GoalDependency;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.GoalMilestoneRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@ExtendWith(MockitoExtension.class)
class LifeGoalAndConflictUnitTests {

	@Mock private LifeGoalRepository goalRepository;
	@Mock private GoalMilestoneRepository milestoneRepository;
	@Mock private GoalDependencyRepository dependencyRepository;
	@Mock private ScheduleEventRepository scheduleRepository;
	@Mock private UserRepository userRepository;
	@Mock private BudgetService budgetService;
	@Mock private CurrentUserService currentUser;

	private UUID userId;
	private User owner;
	private LifeGoalService goalService;
	private ConflictDetectionService conflictService;

	@BeforeEach
	void setUp() throws Exception {
		userId = UUID.randomUUID();
		owner = new User("unit@example.test", "$2a$10$hash", "PERSONAL");
		var idField = User.class.getDeclaredField("id");
		idField.setAccessible(true);
		idField.set(owner, userId);

		goalService = new LifeGoalService(goalRepository, milestoneRepository, dependencyRepository, userRepository, currentUser);
		conflictService = new ConflictDetectionService(
				scheduleRepository, goalRepository, dependencyRepository,
				budgetService, currentUser, Executors.newFixedThreadPool(4));
	}

	@Test
	void rejectsSelfAndCircularGoalDependencies() throws Exception {
		UUID gA = UUID.randomUUID();
		UUID gB = UUID.randomUUID();
		LifeGoal goalA = goal(gA, "Goal A", "HIGH", "IN_PROGRESS", LocalDate.of(2027, 3, 1), 5, 100);
		LifeGoal goalB = goal(gB, "Goal B", "HIGH", "PLANNING", LocalDate.of(2027, 6, 1), 5, 100);

		when(currentUser.requireUserId()).thenReturn(userId);
		when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(owner));

		ApiException selfEx = assertThrows(ApiException.class,
				() -> goalService.addDependency(gA, new GoalDependencyRequest(gA)));
		assertEquals("SELF_DEPENDENCY", selfEx.getCode());

		when(goalRepository.findById(gB)).thenReturn(Optional.of(goalB));
		when(goalRepository.findById(gA)).thenReturn(Optional.of(goalA));
		GoalDependency existingAB = new GoalDependency();
		existingAB.setGoal(goalA);
		existingAB.setDependsOnGoal(goalB);
		when(dependencyRepository.findAllByOwnerId(userId)).thenReturn(List.of(existingAB));

		ApiException cycleEx = assertThrows(ApiException.class,
				() -> goalService.addDependency(gB, new GoalDependencyRequest(gA)));
		assertEquals("CIRCULAR_DEPENDENCY", cycleEx.getCode());
	}

	@Test
	void parallelConflictEngineDetectsAllDeterministicRuleCategories() throws Exception {
		UUID g1Id = UUID.randomUUID();
		UUID g2Id = UUID.randomUUID();
		LifeGoal g1 = goal(g1Id, "Graduate", "HIGH", "IN_PROGRESS", LocalDate.of(2025, 1, 1), 12, 500);
		LifeGoal g2 = goal(g2Id, "Launch App", "HIGH", "IN_PROGRESS", LocalDate.of(2027, 5, 1), 10, 400);
		GoalDependency dep = new GoalDependency();
		dep.setGoal(g2);
		dep.setDependsOnGoal(g1);

		ScheduleEvent e1 = event("Morning Lecture", (short) 0, LocalTime.of(9, 0), 120, "FIXED");
		ScheduleEvent e2 = event("Overlapping Lab", (short) 0, LocalTime.of(10, 0), 120, "FIXED");

		when(currentUser.requireUserId()).thenReturn(userId);
		when(scheduleRepository.findByOwner_Id(userId)).thenReturn(List.of(e1, e2));
		when(goalRepository.findByOwner_Id(userId)).thenReturn(List.of(g1, g2));
		when(dependencyRepository.findAllByOwnerId(userId)).thenReturn(List.of(dep));
		when(budgetService.getUserWeeklyCapacityHours()).thenReturn(new BigDecimal("20.00"));
		when(budgetService.summary()).thenReturn(new BudgetSummaryResponse(
				new BigDecimal("800.00"), new BigDecimal("600.00"), new BigDecimal("200.00"), 1, 1));
		when(budgetService.getUserSavingsTarget()).thenReturn(new BigDecimal("350.00"));

		List<ConflictResponse> conflicts = conflictService.detectConflicts(
				new ConflictDetectionRequest(null, null, null, null, null, LocalDate.of(2026, 11, 1)));
		List<String> types = conflicts.stream().map(ConflictResponse::type).toList();

		assertTrue(types.contains("TIME_DEFICIT"));
		assertTrue(types.contains("COMPETING_PRIORITIES"));
		assertTrue(types.contains("BUDGET_CONSTRAINT"));
		assertTrue(types.contains("GOAL_BUDGET_EXCEEDS_AVAILABLE"));
		assertTrue(types.contains("PAST_DEADLINE"));
		assertTrue(types.contains("GOAL_DEPENDENCY"));
		assertTrue(types.contains("SCHEDULE_OVERLAP"));
	}

	private LifeGoal goal(UUID id, String title, String priority, String status, LocalDate date, int hours, int budget)
			throws Exception {
		LifeGoal g = new LifeGoal();
		var idField = LifeGoal.class.getDeclaredField("id");
		idField.setAccessible(true);
		idField.set(g, id);
		g.setOwner(owner);
		g.setTitle(title);
		g.setCategory("Test");
		g.setPriority(priority);
		g.setStatus(status);
		g.setTargetDate(date);
		g.setRequiredWeeklyHours(BigDecimal.valueOf(hours));
		g.setEstimatedBudget(BigDecimal.valueOf(budget));
		g.setProgressPercent(BigDecimal.ZERO);
		return g;
	}

	private ScheduleEvent event(String title, short day, LocalTime start, int duration, String type) throws Exception {
		ScheduleEvent e = new ScheduleEvent();
		var idField = ScheduleEvent.class.getDeclaredField("id");
		idField.setAccessible(true);
		idField.set(e, UUID.randomUUID());
		e.setOwner(owner);
		e.setTitle(title);
		e.setDayOfWeek(day);
		e.setStartTime(start);
		e.setDurationMinutes(duration);
		e.setRecurrence("WEEKLY");
		e.setEventType(type);
		e.setCategory("Study");
		e.setPriority("HIGH");
		e.setStatus("SCHEDULED");
		return e;
	}
}
