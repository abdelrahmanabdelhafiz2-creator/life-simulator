package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.PlanningCalculator.Inputs;
import com.novaris.lifesimulator.service.PlanningCalculator.Snapshot;

/** Rule-level tests on exact decimals. Mocks replace every repository; no database is used. */
@ExtendWith(MockitoExtension.class)
class ConflictDetectionDecimalRulesTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 8);
	private static final LocalDate FUTURE = LocalDate.of(2027, 6, 30);

	@Mock private ScheduleEventRepository scheduleRepository;
	@Mock private LifeGoalRepository goalRepository;
	@Mock private GoalDependencyRepository dependencyRepository;
	@Mock private BudgetService budgetService;
	@Mock private CurrentUserService currentUser;

	private final UUID userId = UUID.randomUUID();
	private final User owner = PlanningTestData.user(userId, "rules@example.test");
	private ExecutorService executor;
	private ConflictDetectionService service;

	@BeforeEach
	void setUp() {
		executor = Executors.newFixedThreadPool(4);
		service = new ConflictDetectionService(scheduleRepository, goalRepository, dependencyRepository,
				budgetService, currentUser, executor);
	}

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private void stubPlan(String capacity, List<ScheduleEvent> events, List<LifeGoal> goals, String income,
			String expenses, String savings) {
		when(currentUser.requireUserId()).thenReturn(userId);
		when(scheduleRepository.findByOwner_Id(userId)).thenReturn(events);
		when(goalRepository.findByOwner_Id(userId)).thenReturn(goals);
		when(dependencyRepository.findAllByOwnerId(userId)).thenReturn(List.of());
		when(budgetService.getUserWeeklyCapacityHours()).thenReturn(d(capacity));
		when(budgetService.summary()).thenReturn(new BudgetSummaryResponse(
				d(income), d(expenses), d(income).subtract(d(expenses)), 1, 1));
		when(budgetService.getUserSavingsTarget()).thenReturn(d(savings));
	}

	private static ConflictDetectionRequest overrides(String available, String required, String income,
			String expenses, String savings) {
		return new ConflictDetectionRequest(
				available == null ? null : d(available), required == null ? null : d(required),
				income == null ? null : d(income), expenses == null ? null : d(expenses),
				savings == null ? null : d(savings), TODAY);
	}

	private static List<String> types(List<ConflictResponse> conflicts) {
		return conflicts.stream().map(ConflictResponse::type).sorted().toList();
	}

	private static ConflictResponse only(List<ConflictResponse> conflicts, String type) {
		return conflicts.stream().filter(c -> type.equals(c.type())).findFirst()
				.orElseThrow(() -> new AssertionError("no " + type + " in " + types(conflicts)));
	}

	/* ---------- time rules ---------- */

	@Test
	void fx_ls01_default_path_reports_no_time_deficit() {
		stubPlan("12.90", List.of(), List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "10.00"),
				PlanningTestData.goal(owner, "MEDIUM", "PLANNING", "2.60")), "0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(overrides(null, null, null, null, null))));
		assertEquals(List.of(), types(service.detectConflicts(null)));
	}

	@Test
	void deficit_starts_exactly_one_hundredth_over() {
		stubPlan("12.60", List.of(), List.of(PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "12.60")),
				"0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));

		stubPlan("12.60", List.of(), List.of(PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "12.61")),
				"0.00", "0.00", "0.00");
		ConflictResponse deficit = only(service.detectConflicts(null), "TIME_DEFICIT");
		assertEquals("time-deficit", deficit.id());
		assertEquals("HIGH", deficit.severity());
		assertEquals("Your goals require 12.61 hours per week, but only 12.6 hours are available.",
				deficit.explanation());
	}

	@Test
	void fractional_goal_hours_are_no_longer_truncated_away() {
		// Three goals of 0.9 h used to count as 0 h (intValue per goal), hiding a real deficit.
		stubPlan("2.50", List.of(), List.of(
				PlanningTestData.goal(owner, "LOW", "PLANNING", "0.90"),
				PlanningTestData.goal(owner, "LOW", "PLANNING", "0.90"),
				PlanningTestData.goal(owner, "LOW", "PLANNING", "0.90")), "0.00", "0.00", "0.00");
		ConflictResponse deficit = only(service.detectConflicts(null), "TIME_DEFICIT");
		assertEquals("Your goals require 2.7 hours per week, but only 2.5 hours are available.", deficit.explanation());
	}

	@Test
	void available_hours_are_not_floored() {
		// capacity 12.90, goals 12.90: equal, so no deficit. Flooring available to 12 used to raise one.
		stubPlan("12.90", List.of(), List.of(PlanningTestData.goal(owner, "MEDIUM", "PLANNING", "12.90")),
				"0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));
	}

	@Test
	void default_path_and_explicit_baseline_overrides_give_identical_conflicts() {
		stubPlan("40.00", List.of(
				PlanningTestData.event(owner, 1, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 2, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 3, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 4, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 5, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED")),
				List.of(PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "8.00"),
						PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "7.00")),
				"1000.10", "500.00", "500.10");
		List<ConflictResponse> byDefault = service.detectConflicts(null);
		List<ConflictResponse> byOverride = service.detectConflicts(
				overrides("10.00", "15.00", "1000.10", "500.00", "500.10"));
		assertEquals(types(byDefault), types(byOverride));
		assertEquals(List.of("COMPETING_PRIORITIES", "TIME_DEFICIT"), types(byDefault));
	}

	@Test
	void decimal_overrides_replace_stored_hours() {
		stubPlan("40.00", List.of(), List.of(PlanningTestData.goal(owner, "MEDIUM", "PLANNING", "5.00")),
				"0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));
		List<ConflictResponse> tight = service.detectConflicts(overrides("12.00", "12.60", null, null, null));
		assertEquals(List.of("TIME_DEFICIT"), types(tight));
		assertEquals("Your goals require 12.6 hours per week, but only 12 hours are available.",
				only(tight, "TIME_DEFICIT").explanation());
	}

	@Test
	void competing_priorities_needs_two_active_high_goals_and_counts_on_hold_but_not_completed() {
		stubPlan("10.00", List.of(), List.of(PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "11.00")),
				"0.00", "0.00", "0.00");
		assertEquals(List.of("TIME_DEFICIT"), types(service.detectConflicts(null)), "one High goal is not competing");

		stubPlan("10.00", List.of(), List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "6.00"),
				PlanningTestData.goal(owner, "HIGH", "ON_HOLD", "5.50")), "0.00", "0.00", "0.00");
		ConflictResponse competing = only(service.detectConflicts(null), "COMPETING_PRIORITIES");
		assertEquals("competing-priorities", competing.id());
		assertEquals("MEDIUM", competing.severity());
		assertEquals("2 high-priority goals alone require 11.5 hours per week, exceeding your 10 available hours.",
				competing.explanation());

		stubPlan("10.00", List.of(), List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "6.00"),
				PlanningTestData.goal(owner, "HIGH", "COMPLETED", "5.50")), "0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)), "completed High goals are excluded");
	}

	/* ---------- money rules ---------- */

	@Test
	void savings_target_equal_to_balance_is_not_a_constraint_even_through_overrides() {
		stubPlan("40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(overrides(null, null, "1000.10", "500.00", "500.10"))));

		List<ConflictResponse> short1 = service.detectConflicts(overrides(null, null, "1000.10", "500.00", "500.11"));
		ConflictResponse constraint = only(short1, "BUDGET_CONSTRAINT");
		assertEquals("budget-constraint", constraint.id());
		assertEquals("Your monthly balance is 500.10, below the 500.11 savings target.", constraint.explanation());
	}

	@Test
	void goal_budget_equal_to_balance_is_not_a_conflict_but_one_cent_over_is() {
		stubPlan("40.00", List.of(), List.of(
				PlanningTestData.goal(owner, "g", "MEDIUM", "PLANNING", "0.00", "2599.99", FUTURE)),
				"2599.99", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));
		assertEquals(List.of(), types(service.detectConflicts(overrides(null, null, "2599.99", "0.00", "0.00"))));

		stubPlan("40.00", List.of(), List.of(
				PlanningTestData.goal(owner, "g", "MEDIUM", "PLANNING", "0.00", "2600.00", FUTURE)),
				"2599.99", "0.00", "0.00");
		ConflictResponse over = only(service.detectConflicts(null), "GOAL_BUDGET_EXCEEDS_AVAILABLE");
		assertEquals("goal-budget-exceeds-available", over.id());
		assertEquals("Your active goals require 2600.00, but the current monthly balance is only 2599.99.",
				over.explanation());
	}

	@Test
	void current_goal_funding_rule_is_unchanged_whole_cost_versus_one_month_of_balance() {
		stubPlan("40.00", List.of(), List.of(
				PlanningTestData.goal(owner, "g", "MEDIUM", "PLANNING", "0.00", "900.00", LocalDate.of(2027, 11, 8))),
				"300.00", "0.00", "0.00");
		assertEquals(List.of("GOAL_BUDGET_EXCEEDS_AVAILABLE"), types(service.detectConflicts(null)));
	}

	@Test
	void goal_budget_ignores_on_hold_and_completed_goals() {
		stubPlan("40.00", List.of(), List.of(
				PlanningTestData.goal(owner, "g1", "MEDIUM", "ON_HOLD", "0.00", "5000.00", FUTURE),
				PlanningTestData.goal(owner, "g2", "MEDIUM", "COMPLETED", "0.00", "5000.00", FUTURE)),
				"100.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));
	}

	/* ---------- deadlines and schedule ---------- */

	@Test
	void analysis_date_drives_past_deadline_detection() {
		stubPlan("40.00", List.of(), List.of(
				PlanningTestData.goal(owner, "late", "MEDIUM", "PLANNING", "0.00", "0.00", LocalDate.of(2026, 11, 1))),
				"0.00", "0.00", "0.00");
		ConflictResponse past = only(service.detectConflicts(
				new ConflictDetectionRequest(null, null, null, null, null, TODAY)), "PAST_DEADLINE");
		assertEquals("HIGH", past.severity());
		assertEquals(List.of(), types(service.detectConflicts(
				new ConflictDetectionRequest(null, null, null, null, null, LocalDate.of(2026, 10, 31)))));
	}

	@Test
	void cancelled_fixed_events_do_not_overlap_but_scheduled_ones_do() {
		ScheduleEvent first = PlanningTestData.event(owner, 1, "09:00", 240, "WEEKLY", "FIXED", "SCHEDULED");
		ScheduleEvent cancelled = PlanningTestData.event(owner, 1, "10:00", 120, "WEEKLY", "FIXED", "CANCELLED");
		stubPlan("40.00", List.of(first, cancelled), List.of(), "0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));

		ScheduleEvent second = PlanningTestData.event(owner, 1, "10:00", 120, "WEEKLY", "FIXED", "SCHEDULED");
		stubPlan("40.00", List.of(first, second), List.of(), "0.00", "0.00", "0.00");
		ConflictResponse overlap = only(service.detectConflicts(null), "SCHEDULE_OVERLAP");
		assertEquals("HIGH", overlap.severity());
	}

	/* ---------- robustness and data access ---------- */

	@Test
	void missing_hours_and_budgets_do_not_break_detection() {
		stubPlan("40.00", List.of(), List.of(
				PlanningTestData.goal(owner, "empty", "HIGH", "IN_PROGRESS", null, null, FUTURE)),
				"0.00", "0.00", "0.00");
		assertEquals(List.of(), types(service.detectConflicts(null)));
	}

	@Test
	void detection_reads_the_authenticated_users_data_exactly_once() {
		stubPlan("40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		service.detectConflicts(overrides("1.00", "2.00", "3.00", "4.00", "5.00"));
		verify(scheduleRepository, times(1)).findByOwner_Id(userId);
		verify(goalRepository, times(1)).findByOwner_Id(userId);
		verify(dependencyRepository, times(1)).findAllByOwnerId(userId);
		verify(budgetService, times(1)).summary();
	}

	@Test
	void detect_over_a_snapshot_never_touches_a_repository() {
		Snapshot snapshot = new Snapshot(List.of(), List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "13.00")), List.of(),
				d("12.90"), d("0"), d("0"), d("0"));
		List<ConflictResponse> conflicts = service.detect(snapshot, snapshot.baselineInputs(), TODAY);
		assertEquals(List.of("TIME_DEFICIT"), types(conflicts));
		verify(scheduleRepository, times(0)).findByOwner_Id(userId);
		Inputs scenario = snapshot.baselineInputs().withOverrides(d("13.00"), null, null, null, null);
		assertTrue(service.detect(snapshot, scenario, TODAY).isEmpty());
	}
}
