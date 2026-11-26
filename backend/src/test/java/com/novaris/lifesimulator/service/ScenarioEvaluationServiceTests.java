package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.ScenarioIssue;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScenarioModification;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.WhatIfScenario;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScenarioModificationRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.repository.WhatIfScenarioRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

/**
 * Service-level tests of scenario evaluation: snapshot consistency, user isolation, validation, contradiction
 * warnings and precision. Repositories are mocks; no database is used.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ScenarioEvaluationServiceTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 8);

	@Mock private WhatIfScenarioRepository scenarioRepository;
	@Mock private ScenarioModificationRepository modificationRepository;
	@Mock private ScheduleEventRepository scheduleRepository;
	@Mock private LifeGoalRepository goalRepository;
	@Mock private GoalDependencyRepository dependencyRepository;
	@Mock private BudgetService budgetService;
	@Mock private CurrentUserService currentUser;

	private final UUID userA = UUID.randomUUID();
	private final UUID userB = UUID.randomUUID();
	private final User ownerA = PlanningTestData.user(userA, "a@example.test");
	private final User ownerB = PlanningTestData.user(userB, "b@example.test");
	private final AtomicReference<UUID> authenticated = new AtomicReference<>(userA);

	private ExecutorService executor;
	private ConflictDetectionService conflictService;
	private WhatIfScenarioService service;

	@BeforeEach
	void setUp() {
		executor = Executors.newFixedThreadPool(4);
		conflictService = spy(new ConflictDetectionService(scheduleRepository, goalRepository, dependencyRepository,
				budgetService, currentUser, executor));
		service = new WhatIfScenarioService(scenarioRepository, modificationRepository, conflictService, currentUser);
		when(currentUser.requireUserId()).thenAnswer(invocation -> authenticated.get());
		when(dependencyRepository.findAllByOwnerId(any())).thenReturn(List.of());
	}

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private void plan(UUID user, String capacity, List<ScheduleEvent> events, List<LifeGoal> goals, String income,
			String expenses, String savings) {
		when(scheduleRepository.findByOwner_Id(user)).thenReturn(events);
		when(goalRepository.findByOwner_Id(user)).thenReturn(goals);
		capacityOf.put(user, d(capacity));
		when(budgetService.getUserWeeklyCapacityHours()).thenAnswer(i -> capacityOf.get(authenticated.get()));
		summaryOf.put(user, new BudgetSummaryResponse(d(income), d(expenses), d(income).subtract(d(expenses)), 1, 1));
		savingsOf.put(user, d(savings));
		when(budgetService.summary()).thenAnswer(i -> summaryOf.get(authenticated.get()));
		when(budgetService.getUserSavingsTarget()).thenAnswer(i -> savingsOf.get(authenticated.get()));
	}

	private final Map<UUID, BigDecimal> capacityOf = new HashMap<>();
	private final Map<UUID, BudgetSummaryResponse> summaryOf = new HashMap<>();
	private final Map<UUID, BigDecimal> savingsOf = new HashMap<>();

	private static Map<String, BigDecimal> mods(String... keyValues) {
		Map<String, BigDecimal> map = new HashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put(keyValues[i], d(keyValues[i + 1]));
		}
		return map;
	}

	private static List<String> types(List<ConflictResponse> conflicts) {
		return conflicts.stream().map(ConflictResponse::type).sorted().toList();
	}

	private static List<String> codes(ScenarioEvaluationResponse response) {
		return response.issues().stream().map(ScenarioIssue::code).sorted().toList();
	}

	private static void assertDecimal(String expected, BigDecimal actual) {
		assertEquals(0, d(expected).compareTo(actual), "expected " + expected + " but was " + actual);
	}

	private List<ScheduleEvent> thirtyCommittedHours(User owner) {
		return List.of(
				PlanningTestData.event(owner, 1, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 2, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 3, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 4, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"),
				PlanningTestData.event(owner, 5, "08:00", 360, "WEEKLY", "FIXED", "SCHEDULED"));
	}

	/* ---------- baseline and snapshot ---------- */

	@Test
	void empty_modifications_evaluate_only_the_baseline_with_one_detection_pass() {
		plan(userA, "12.90", List.of(), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "10.00"),
				PlanningTestData.goal(ownerA, "MEDIUM", "PLANNING", "2.60")), "0.00", "0.00", "0.00");

		ScenarioEvaluationResponse response = service.evaluateAdHoc(Map.of(), TODAY);

		assertEquals(TODAY, response.analysisDate());
		assertDecimal("12.90", response.baseline().availableWeeklyHours());
		assertDecimal("12.60", response.baseline().requiredGoalHours());
		assertDecimal("0.30", response.baseline().weeklyTimeBalance());
		assertEquals(response.baseline(), response.scenario());
		assertEquals(List.of(), response.baselineConflicts());
		assertEquals(List.of(), response.resolvedConflicts());
		assertEquals(List.of(), response.addedConflicts());
		assertDecimal("0.00", response.deltas().weeklyTimeBalance());
		assertEquals(0, response.deltas().conflictCount());
		assertEquals(List.of(), response.issues());
		verify(conflictService, times(1)).detect(any(), any(), any());
	}

	@Test
	void null_modifications_and_missing_date_default_to_the_baseline_for_today() {
		plan(userA, "40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(null, null);
		assertNotNull(response.analysisDate());
		assertEquals(response.baseline(), response.scenario());
	}

	@Test
	void changed_modifications_run_exactly_two_detection_passes() {
		plan(userA, "40.00", List.of(), List.of(), "1000.00", "800.00", "150.00");
		service.evaluateAdHoc(mods("MONTHLY_EXPENSES", "900.00"), TODAY);
		verify(conflictService, times(2)).detect(any(), any(), any());
	}

	@Test
	void modifications_equal_to_the_baseline_need_only_one_pass() {
		plan(userA, "40.00", List.of(), List.of(), "1000.00", "800.00", "150.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("MONTHLY_EXPENSES", "800.00"), TODAY);
		verify(conflictService, times(1)).detect(any(), any(), any());
		assertEquals(response.baseline(), response.scenario());
	}

	@Test
	void baseline_and_scenario_come_from_one_snapshot_even_if_stored_data_changes_between_reads() {
		LifeGoal small = PlanningTestData.goal(ownerA, "MEDIUM", "PLANNING", "10.00");
		LifeGoal huge = PlanningTestData.goal(ownerA, "MEDIUM", "PLANNING", "50.00");
		plan(userA, "40.00", List.of(), List.of(small), "0.00", "0.00", "0.00");
		// A second read would return different goals; the service must not perform one.
		when(goalRepository.findByOwner_Id(userA)).thenReturn(List.of(small), List.of(huge), List.of(huge));

		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("AVAILABLE_WEEKLY_HOURS", "20.00"), TODAY);

		assertDecimal("10.00", response.baseline().requiredGoalHours());
		assertDecimal("10.00", response.scenario().requiredGoalHours());
		assertEquals(List.of(), response.baselineConflicts());
		assertEquals(List.of(), response.scenarioConflicts());
		verify(goalRepository, times(1)).findByOwner_Id(userA);
		verify(scheduleRepository, times(1)).findByOwner_Id(userA);
		verify(dependencyRepository, times(1)).findAllByOwnerId(userA);
		verify(budgetService, times(1)).summary();
		verify(budgetService, times(1)).getUserWeeklyCapacityHours();
		verify(budgetService, times(1)).getUserSavingsTarget();
	}

	/* ---------- user isolation and authentication ---------- */

	@Test
	void evaluation_uses_only_the_authenticated_users_data() {
		plan(userA, "40.00", List.of(), List.of(PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "10.00")),
				"1000.00", "400.00", "100.00");
		plan(userB, "20.00", List.of(), List.of(PlanningTestData.goal(ownerB, "HIGH", "IN_PROGRESS", "25.00")),
				"300.00", "500.00", "0.00");

		authenticated.set(userA);
		ScenarioEvaluationResponse forA = service.evaluateAdHoc(Map.of(), TODAY);
		assertDecimal("40.00", forA.baseline().weeklyCapacityHours());
		assertDecimal("10.00", forA.baseline().requiredGoalHours());
		assertDecimal("600.00", forA.baseline().monthlyBalance());
		assertEquals(List.of(), forA.baselineConflicts());
		verify(goalRepository, never()).findByOwner_Id(userB);
		verify(scheduleRepository, never()).findByOwner_Id(userB);

		authenticated.set(userB);
		ScenarioEvaluationResponse forB = service.evaluateAdHoc(Map.of(), TODAY);
		assertDecimal("20.00", forB.baseline().weeklyCapacityHours());
		assertDecimal("25.00", forB.baseline().requiredGoalHours());
		assertDecimal("-200.00", forB.baseline().monthlyBalance());
		assertEquals(List.of("BUDGET_CONSTRAINT", "TIME_DEFICIT"), types(forB.baselineConflicts()));
	}

	@Test
	void an_unauthenticated_call_fails_before_any_data_is_read() {
		doThrow(new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required."))
				.when(currentUser).requireUserId();
		ApiException failure = assertThrows(ApiException.class, () -> service.evaluateAdHoc(Map.of(), TODAY));
		assertEquals("UNAUTHORIZED", failure.getCode());
		verify(scheduleRepository, never()).findByOwner_Id(any());
		verify(goalRepository, never()).findByOwner_Id(any());
		verify(budgetService, never()).summary();
	}

	@Test
	void a_saved_scenario_of_another_user_is_not_found() {
		UUID scenarioId = UUID.randomUUID();
		WhatIfScenario foreign = new WhatIfScenario();
		PlanningTestData.setId(foreign, scenarioId);
		foreign.setOwner(ownerB);
		foreign.setName("Not yours");
		when(scenarioRepository.findWithModificationsById(scenarioId)).thenReturn(Optional.of(foreign));

		authenticated.set(userA);
		ApiException failure = assertThrows(ApiException.class, () -> service.evaluate(scenarioId));
		assertEquals("SCENARIO_NOT_FOUND", failure.getCode());
		verify(scheduleRepository, never()).findByOwner_Id(any());
	}

	/* ---------- scenarios, deltas and precision ---------- */

	@Test
	void money_scenario_adds_a_budget_constraint_and_reports_exact_deltas() {
		plan(userA, "40.00", List.of(), List.of(), "1000.00", "800.00", "150.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("MONTHLY_EXPENSES", "900.00"), TODAY);

		assertEquals(List.of(), response.baselineConflicts());
		assertEquals(List.of("BUDGET_CONSTRAINT"), types(response.scenarioConflicts()));
		assertEquals(List.of("BUDGET_CONSTRAINT"), types(response.addedConflicts()));
		assertDecimal("50.00", response.baseline().savingsGap());
		assertDecimal("-50.00", response.scenario().savingsGap());
		assertDecimal("100.00", response.deltas().monthlyExpenses());
		assertDecimal("-100.00", response.deltas().monthlyBalance());
		assertDecimal("-100.00", response.deltas().savingsGap());
		assertEquals(1, response.deltas().conflictCount());
		assertEquals(0, response.baseline().conflictCount());
		assertEquals(1, response.scenario().conflictCount());
	}

	@Test
	void metrics_and_conflicts_agree_at_exact_equality() {
		plan(userA, "40.00", List.of(), List.of(), "1000.10", "500.00", "500.10");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(Map.of(), TODAY);
		assertDecimal("500.10", response.baseline().monthlyBalance());
		assertDecimal("0.00", response.baseline().savingsGap());
		assertEquals(List.of(), response.baselineConflicts(), "a zero savings gap must not raise a constraint");

		ScenarioEvaluationResponse atTarget = service.evaluateAdHoc(mods("SAVINGS_TARGET", "500.10"), TODAY);
		assertEquals(List.of(), atTarget.scenarioConflicts());
		ScenarioEvaluationResponse above = service.evaluateAdHoc(mods("SAVINGS_TARGET", "500.11"), TODAY);
		assertEquals(List.of("BUDGET_CONSTRAINT"), types(above.scenarioConflicts()));
		assertDecimal("-0.01", above.scenario().savingsGap());
	}

	@Test
	void decimal_hours_scenario_reports_the_exact_deficit() {
		plan(userA, "12.90", List.of(), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "10.00"),
				PlanningTestData.goal(ownerA, "MEDIUM", "PLANNING", "2.60")), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("AVAILABLE_WEEKLY_HOURS", "12.00"), TODAY);
		assertDecimal("-0.60", response.scenario().weeklyTimeBalance());
		assertDecimal("-0.90", response.deltas().weeklyTimeBalance());
		assertEquals(List.of("TIME_DEFICIT"), types(response.addedConflicts()));
		assertEquals(List.of(), response.issues());
	}

	@Test
	void values_with_more_than_two_decimals_are_rounded_half_up() {
		plan(userA, "40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("REQUIRED_GOAL_HOURS", "12.345"), TODAY);
		assertDecimal("12.35", response.scenario().requiredGoalHours());
	}

	/* ---------- contradiction warnings (LS-03) ---------- */

	@Test
	void required_hours_below_high_priority_hours_are_reported_but_still_evaluated() {
		plan(userA, "40.00", thirtyCommittedHours(ownerA), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "8.00"),
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "7.00"),
				PlanningTestData.goal(ownerA, "MEDIUM", "PLANNING", "2.00")), "0.00", "0.00", "0.00");

		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("REQUIRED_GOAL_HOURS", "5.00"), TODAY);

		assertEquals(List.of("COMPETING_PRIORITIES", "TIME_DEFICIT"), types(response.baselineConflicts()));
		assertEquals(List.of("COMPETING_PRIORITIES"), types(response.scenarioConflicts()));
		assertEquals(List.of("TIME_DEFICIT"), types(response.resolvedConflicts()));
		assertEquals(List.of("SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY"), codes(response));
		ScenarioIssue issue = response.issues().get(0);
		assertEquals("WARNING", issue.severity());
		assertEquals(List.of("REQUIRED_GOAL_HOURS"), issue.fields());
		assertEquals("Required goal hours (5) are lower than the 15 hours needed by your 2 active High-priority goals."
				+ " Edit those goals in Life Map to model this change; time results may not be meaningful.", issue.message());
		assertDecimal("15.00", response.scenario().highPriorityRequiredHours());
	}

	@Test
	void a_single_high_priority_goal_is_covered_by_the_issue_even_though_no_conflict_fires() {
		plan(userA, "40.00", thirtyCommittedHours(ownerA), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "15.00")), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("REQUIRED_GOAL_HOURS", "5.00"), TODAY);
		assertEquals(List.of(), response.scenarioConflicts());
		assertEquals(List.of("SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY"), codes(response));
		assertTrue(response.issues().get(0).message().contains("1 active High-priority goal."));
	}

	@Test
	void on_hold_high_priority_goals_take_part_in_the_contradiction_check() {
		plan(userA, "40.00", List.of(), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "ON_HOLD", "6.00"),
				PlanningTestData.goal(ownerA, "HIGH", "COMPLETED", "9.00")), "0.00", "0.00", "0.00");
		assertEquals(List.of("SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY"),
				codes(service.evaluateAdHoc(mods("REQUIRED_GOAL_HOURS", "5.99"), TODAY)));
		assertEquals(List.of(), codes(service.evaluateAdHoc(mods("REQUIRED_GOAL_HOURS", "6.00"), TODAY)));
	}

	@Test
	void available_hours_above_capacity_are_reported() {
		plan(userA, "40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods("AVAILABLE_WEEKLY_HOURS", "45.00"), TODAY);
		assertEquals(List.of("SCENARIO_AVAILABLE_EXCEEDS_CAPACITY"), codes(response));
		assertEquals("Available hours (45) are higher than your weekly capacity (40). Change weekly capacity in Settings,"
				+ " or lower this value.", response.issues().get(0).message());
		assertEquals(List.of(), codes(service.evaluateAdHoc(mods("AVAILABLE_WEEKLY_HOURS", "40.00"), TODAY)));
	}

	@Test
	void both_contradictions_can_be_reported_together() {
		plan(userA, "40.00", thirtyCommittedHours(ownerA), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "8.00"),
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "7.00")), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(
				mods("AVAILABLE_WEEKLY_HOURS", "45.00", "REQUIRED_GOAL_HOURS", "5.00"), TODAY);
		assertEquals(List.of("SCENARIO_AVAILABLE_EXCEEDS_CAPACITY", "SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY"), codes(response));
		assertEquals(List.of(), response.scenarioConflicts());
	}

	@Test
	void the_stored_plan_alone_never_produces_issues() {
		plan(userA, "10.00", List.of(PlanningTestData.event(ownerA, 1, "08:00", 720, "WEEKLY")), List.of(
				PlanningTestData.goal(ownerA, "HIGH", "IN_PROGRESS", "30.00")), "0.00", "0.00", "0.00");
		assertEquals(List.of(), service.evaluateAdHoc(Map.of(), TODAY).issues(),
				"over-commitment and an infeasible plan are conflicts or clamps, not scenario contradictions");
	}

	/* ---------- hard validation ---------- */

	private ApiException rejected(Map<String, BigDecimal> modifications) {
		return assertThrows(ApiException.class, () -> service.evaluateAdHoc(modifications, TODAY));
	}

	@Test
	void unknown_fields_are_rejected_with_the_existing_code() {
		ApiException failure = rejected(mods("NOT_A_FIELD", "1.00"));
		assertEquals("INVALID_SCENARIO_FIELD", failure.getCode());
		assertEquals(HttpStatus.BAD_REQUEST, failure.getStatus());
	}

	@Test
	void negative_null_and_over_bound_values_are_rejected() {
		assertEquals("INVALID_SCENARIO_VALUE", rejected(mods("MONTHLY_INCOME", "-0.01")).getCode());
		assertEquals("INVALID_SCENARIO_VALUE", rejected(mods("AVAILABLE_WEEKLY_HOURS", "168.01")).getCode());
		assertEquals("INVALID_SCENARIO_VALUE", rejected(mods("REQUIRED_GOAL_HOURS", "10000.00")).getCode());
		assertEquals("INVALID_SCENARIO_VALUE", rejected(mods("MONTHLY_EXPENSES", "10000000000.00")).getCode());
		assertEquals("INVALID_SCENARIO_VALUE", rejected(mods("SAVINGS_TARGET", "10000000000.00")).getCode());
		Map<String, BigDecimal> withNull = new HashMap<>();
		withNull.put("MONTHLY_INCOME", null);
		assertEquals("INVALID_SCENARIO_VALUE", rejected(withNull).getCode());
		verify(scheduleRepository, never()).findByOwner_Id(any());
	}

	@Test
	void values_exactly_at_the_bounds_are_accepted() {
		plan(userA, "40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		ScenarioEvaluationResponse response = service.evaluateAdHoc(mods(
				"AVAILABLE_WEEKLY_HOURS", "168.00", "REQUIRED_GOAL_HOURS", "9999.99",
				"MONTHLY_INCOME", "9999999999.99", "MONTHLY_EXPENSES", "0.00", "SAVINGS_TARGET", "0.00"), TODAY);
		assertDecimal("168.00", response.scenario().availableWeeklyHours());
		assertDecimal("9999999999.99", response.scenario().monthlyIncome());
	}

	@Test
	void values_that_round_to_a_legal_amount_are_accepted() {
		plan(userA, "40.00", List.of(), List.of(), "0.00", "0.00", "0.00");
		assertDecimal("0.00", service.evaluateAdHoc(mods("MONTHLY_INCOME", "-0.004"), TODAY).scenario().monthlyIncome());
	}

	/* ---------- saved scenarios ---------- */

	@Test
	void saved_scenarios_with_legacy_out_of_range_values_still_evaluate() {
		UUID scenarioId = UUID.randomUUID();
		WhatIfScenario scenario = new WhatIfScenario();
		PlanningTestData.setId(scenario, scenarioId);
		scenario.setOwner(ownerA);
		scenario.setName("Legacy");
		when(scenarioRepository.findWithModificationsById(scenarioId)).thenReturn(Optional.of(scenario));
		ScenarioModification stored = new ScenarioModification();
		stored.setScenario(scenario);
		stored.setFieldName("AVAILABLE_WEEKLY_HOURS");
		stored.setNumericValue(d("200.00"));
		when(modificationRepository.findByScenario_Id(scenarioId)).thenReturn(List.of(stored));
		plan(userA, "40.00", List.of(), List.of(), "0.00", "0.00", "0.00");

		ScenarioEvaluationResponse response = service.evaluate(scenarioId);

		assertEquals(scenarioId, response.scenarioId());
		assertEquals("Legacy", response.scenarioName());
		assertDecimal("200.00", response.scenario().availableWeeklyHours());
		assertEquals(List.of("SCENARIO_AVAILABLE_EXCEEDS_CAPACITY"), codes(response));
	}

	@Test
	void adding_a_modification_validates_rounds_and_enforces_ownership() {
		UUID scenarioId = UUID.randomUUID();
		WhatIfScenario mine = new WhatIfScenario();
		PlanningTestData.setId(mine, scenarioId);
		mine.setOwner(ownerA);
		mine.setName("Mine");
		// Writers load the scenario through an owner-scoped locking query: it returns the row for its owner only.
		when(scenarioRepository.findByIdAndOwnerIdForUpdate(scenarioId, userA)).thenReturn(Optional.of(mine));
		when(scenarioRepository.findByIdAndOwnerIdForUpdate(scenarioId, userB)).thenReturn(Optional.empty());
		when(modificationRepository.save(any(ScenarioModification.class))).thenAnswer(i -> i.getArgument(0));

		ScenarioModification saved = service.addModification(scenarioId, "MONTHLY_INCOME", d("150.456"));
		assertDecimal("150.46", saved.getNumericValue());
		assertEquals(2, saved.getNumericValue().scale());

		ApiException badField = assertThrows(ApiException.class,
				() -> service.addModification(scenarioId, "NOPE", d("1.00")));
		assertEquals("INVALID_SCENARIO_FIELD", badField.getCode());
		ApiException badValue = assertThrows(ApiException.class,
				() -> service.addModification(scenarioId, "AVAILABLE_WEEKLY_HOURS", d("200.00")));
		assertEquals("INVALID_SCENARIO_VALUE", badValue.getCode());
		verify(modificationRepository, times(1)).save(any(ScenarioModification.class));

		authenticated.set(userB);
		ApiException foreign = assertThrows(ApiException.class,
				() -> service.addModification(scenarioId, "MONTHLY_INCOME", d("1.00")));
		assertEquals("SCENARIO_NOT_FOUND", foreign.getCode());
	}
}
