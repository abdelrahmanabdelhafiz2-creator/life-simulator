package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.Metrics;
import com.novaris.lifesimulator.entity.ExpenseEntry;
import com.novaris.lifesimulator.entity.IncomeEntry;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.repository.ExpenseEntryRepository;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.IncomeEntryRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScenarioModificationRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.repository.WhatIfScenarioRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

import tools.jackson.databind.json.JsonMapper;

/**
 * Runs the shared golden vectors ({@code calculation-vectors/plan-vectors.json}) through the real
 * {@link BudgetService}, {@link ConflictDetectionService} and {@link WhatIfScenarioService} with mocked
 * repositories (no database). The expected values in the file were derived by hand from the approved rules, not
 * by running this code. The frontend demo engine is checked against the same file.
 */
class CalculationVectorTests {

	private static final String RESOURCE = "/calculation-vectors/plan-vectors.json";
	private static final List<String> METRIC_FIELDS = List.of(
			"weeklyCapacityHours", "committedWeeklyHours", "availableWeeklyHours", "requiredGoalHours",
			"weeklyTimeBalance", "highPriorityRequiredHours", "monthlyIncome", "monthlyExpenses", "monthlyBalance",
			"savingsTarget", "savingsGap", "activeGoalBudget");

	@SuppressWarnings("unchecked")
	private static Map<String, Object> loadFile() {
		try (InputStream in = CalculationVectorTests.class.getResourceAsStream(RESOURCE)) {
			assertNotNull(in, "missing test resource " + RESOURCE);
			return JsonMapper.builder().build().readValue(in, Map.class);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> vectors() {
		return (List<Map<String, Object>>) loadFile().get("vectors");
	}

	@Test
	void the_vector_file_is_present_complete_and_marks_the_reconstructed_fixture() {
		List<Map<String, Object>> vectors = vectors();
		assertTrue(vectors.size() >= 20, "expected at least 20 vectors but found " + vectors.size());
		List<String> ids = vectors.stream().map(v -> (String) v.get("id")).toList();
		assertEquals(ids.size(), ids.stream().distinct().count(), "vector ids must be unique");
		Map<String, Object> ls01 = vectors.stream().filter(v -> "LS01-A".equals(v.get("id"))).findFirst().orElseThrow();
		assertEquals(Boolean.TRUE, ls01.get("reconstructed"), "FX-LS01 must stay labelled as reconstructed");
		for (Map<String, Object> vector : vectors) {
			Map<String, Object> baseline = map(map(vector, "expected"), "baseline");
			for (String field : METRIC_FIELDS) {
				assertNotNull(baseline.get(field), vector.get("id") + " is missing baseline." + field);
			}
		}
	}

	@TestFactory
	Stream<DynamicTest> every_vector_matches_the_backend() {
		return vectors().stream().map(v -> DynamicTest.dynamicTest((String) v.get("id"), () -> run(v)));
	}

	@SuppressWarnings("unchecked")
	private void run(Map<String, Object> vector) {
		String id = (String) vector.get("id");
		Map<String, Object> input = map(vector, "input");
		Map<String, Object> expected = map(vector, "expected");
		LocalDate analysisDate = LocalDate.parse((String) input.get("analysisDate"));

		UUID userId = UUID.randomUUID();
		User owner = PlanningTestData.user(userId, "vector@example.test");
		List<ScheduleEvent> events = new ArrayList<>();
		for (Map<String, Object> e : list(input, "events")) {
			events.add(PlanningTestData.event(owner, ((Number) e.get("dayOfWeek")).intValue(), (String) e.get("startTime"),
					((Number) e.get("durationMinutes")).intValue(), (String) e.get("recurrence"),
					(String) e.get("eventType"), (String) e.getOrDefault("status", "SCHEDULED")));
		}
		List<LifeGoal> goals = new ArrayList<>();
		for (Map<String, Object> g : list(input, "goals")) {
			goals.add(PlanningTestData.goal(owner, (String) g.get("title"), (String) g.get("priority"),
					(String) g.get("status"), (String) g.get("requiredWeeklyHours"), (String) g.get("estimatedBudget"),
					LocalDate.parse((String) g.get("targetDate"))));
		}
		List<IncomeEntry> incomes = new ArrayList<>();
		for (Map<String, Object> i : list(input, "income")) {
			incomes.add(new IncomeEntry(owner, "income", new BigDecimal((String) i.get("amount")),
					(String) i.get("frequency"), "Other", analysisDate));
		}
		List<ExpenseEntry> expenses = new ArrayList<>();
		for (Map<String, Object> x : list(input, "expenses")) {
			expenses.add(new ExpenseEntry(owner, "expense", new BigDecimal((String) x.get("amount")),
					(String) x.get("frequency"), "Other", analysisDate));
		}
		Map<String, BigDecimal> modifications = new LinkedHashMap<>();
		map(input, "modifications").forEach((k, v) -> modifications.put(k, new BigDecimal((String) v)));

		// 1. The pure calculator, straight from the lists.
		Map<String, Object> expectedBaseline = map(expected, "baseline");
		BigDecimal capacity = new BigDecimal((String) input.get("weeklyCapacityHours"));
		BigDecimal committed = PlanningCalculator.committedWeeklyHours(events);
		assertDecimal(id, "committed (calculator)", (String) expectedBaseline.get("committedWeeklyHours"), committed);
		assertDecimal(id, "available (calculator)", (String) expectedBaseline.get("availableWeeklyHours"),
				PlanningCalculator.availableWeeklyHours(capacity, committed));
		assertDecimal(id, "required (calculator)", (String) expectedBaseline.get("requiredGoalHours"),
				PlanningCalculator.requiredWeeklyHours(goals));
		assertDecimal(id, "high priority (calculator)", (String) expectedBaseline.get("highPriorityRequiredHours"),
				PlanningCalculator.highPriorityRequiredHours(goals));
		assertDecimal(id, "goal budget (calculator)", (String) expectedBaseline.get("activeGoalBudget"),
				PlanningCalculator.activeGoalBudget(goals));

		// 2. The real services over mocked repositories.
		ExecutorService executor = Executors.newFixedThreadPool(4);
		try {
			CurrentUserService currentUser = mock(CurrentUserService.class);
			when(currentUser.requireUserId()).thenReturn(userId);
			when(currentUser.requireUser()).thenReturn(owner);
			ScheduleEventRepository scheduleRepository = mock(ScheduleEventRepository.class);
			when(scheduleRepository.findByOwner_Id(userId)).thenReturn(events);
			LifeGoalRepository goalRepository = mock(LifeGoalRepository.class);
			when(goalRepository.findByOwner_Id(userId)).thenReturn(goals);
			GoalDependencyRepository dependencyRepository = mock(GoalDependencyRepository.class);
			when(dependencyRepository.findAllByOwnerId(userId)).thenReturn(List.of());
			IncomeEntryRepository incomeRepository = mock(IncomeEntryRepository.class);
			when(incomeRepository.findByOwner_Id(userId)).thenReturn(incomes);
			ExpenseEntryRepository expenseRepository = mock(ExpenseEntryRepository.class);
			when(expenseRepository.findByOwner_Id(userId)).thenReturn(expenses);
			UserPreferencesRepository preferencesRepository = mock(UserPreferencesRepository.class);
			when(preferencesRepository.findByUserId(userId)).thenReturn(Optional.of(new UserPreferences(owner, "light",
					"English", true, capacity, new BigDecimal((String) input.get("savingsTarget")))));

			BudgetService budgetService = new BudgetService(incomeRepository, expenseRepository, preferencesRepository, currentUser);
			ConflictDetectionService conflictService = new ConflictDetectionService(scheduleRepository, goalRepository,
					dependencyRepository, budgetService, currentUser, executor);
			WhatIfScenarioService scenarioService = new WhatIfScenarioService(mock(WhatIfScenarioRepository.class),
					mock(ScenarioModificationRepository.class), conflictService, currentUser);

			ScenarioEvaluationResponse response = scenarioService.evaluateAdHoc(modifications, analysisDate);

			assertMetrics(id, "baseline", expectedBaseline, response.baseline());
			Map<String, Object> expectedScenario = expected.containsKey("scenario") ? map(expected, "scenario") : expectedBaseline;
			assertMetrics(id, "scenario", expectedScenario, response.scenario());
			if (expected.containsKey("deltas")) {
				Map<String, Object> deltas = map(expected, "deltas");
				assertDecimal(id, "delta available", (String) deltas.get("availableWeeklyHours"), response.deltas().availableWeeklyHours());
				assertDecimal(id, "delta required", (String) deltas.get("requiredGoalHours"), response.deltas().requiredGoalHours());
				assertDecimal(id, "delta balance", (String) deltas.get("weeklyTimeBalance"), response.deltas().weeklyTimeBalance());
				assertDecimal(id, "delta income", (String) deltas.get("monthlyIncome"), response.deltas().monthlyIncome());
				assertDecimal(id, "delta expenses", (String) deltas.get("monthlyExpenses"), response.deltas().monthlyExpenses());
				assertDecimal(id, "delta monthly balance", (String) deltas.get("monthlyBalance"), response.deltas().monthlyBalance());
				assertDecimal(id, "delta savings gap", (String) deltas.get("savingsGap"), response.deltas().savingsGap());
				assertEquals(((Number) deltas.get("conflictCount")).intValue(), response.deltas().conflictCount(), id + " delta conflictCount");
			}
			assertEquals(strings(expected, "baselineConflictTypes"), types(response.baselineConflicts()), id + " baseline conflicts");
			assertEquals(strings(expected, "scenarioConflictTypes"), types(response.scenarioConflicts()), id + " scenario conflicts");
			assertEquals(strings(expected, "resolvedConflictTypes"), types(response.resolvedConflicts()), id + " resolved conflicts");
			assertEquals(strings(expected, "addedConflictTypes"), types(response.addedConflicts()), id + " added conflicts");
			assertEquals(strings(expected, "issueCodes"),
					response.issues().stream().map(i -> i.code()).sorted().toList(), id + " issues");
			assertEquals(response.baselineConflicts().size(), response.baseline().conflictCount());
			assertEquals(response.scenarioConflicts().size(), response.scenario().conflictCount());

			// 3. The default Conflict Center path must agree with the evaluation baseline for the same data.
			List<ConflictResponse> byDefault = conflictService.detectConflicts(
					new ConflictDetectionRequest(null, null, null, null, null, analysisDate));
			assertEquals(strings(expected, "baselineConflictTypes"), types(byDefault), id + " default detection path");
		} finally {
			executor.shutdownNow();
		}
	}

	private static void assertMetrics(String id, String which, Map<String, Object> expected, Metrics actual) {
		Map<String, BigDecimal> values = new LinkedHashMap<>();
		values.put("weeklyCapacityHours", actual.weeklyCapacityHours());
		values.put("committedWeeklyHours", actual.committedWeeklyHours());
		values.put("availableWeeklyHours", actual.availableWeeklyHours());
		values.put("requiredGoalHours", actual.requiredGoalHours());
		values.put("weeklyTimeBalance", actual.weeklyTimeBalance());
		values.put("highPriorityRequiredHours", actual.highPriorityRequiredHours());
		values.put("monthlyIncome", actual.monthlyIncome());
		values.put("monthlyExpenses", actual.monthlyExpenses());
		values.put("monthlyBalance", actual.monthlyBalance());
		values.put("savingsTarget", actual.savingsTarget());
		values.put("savingsGap", actual.savingsGap());
		values.put("activeGoalBudget", actual.activeGoalBudget());
		for (String field : METRIC_FIELDS) {
			assertDecimal(id, which + "." + field, (String) expected.get(field), values.get(field));
		}
	}

	private static void assertDecimal(String id, String what, String expected, BigDecimal actual) {
		assertNotNull(actual, id + " " + what + " is null");
		assertEquals(0, new BigDecimal(expected).compareTo(actual), id + " " + what + ": expected " + expected + " but was " + actual);
		assertEquals(2, actual.scale(), id + " " + what + " must be published at scale 2 but was " + actual);
	}

	private static List<String> types(List<ConflictResponse> conflicts) {
		return conflicts.stream().map(ConflictResponse::type).sorted().toList();
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> map(Map<String, Object> parent, String key) {
		return (Map<String, Object>) parent.get(key);
	}

	@SuppressWarnings("unchecked")
	private static List<Map<String, Object>> list(Map<String, Object> parent, String key) {
		return (List<Map<String, Object>>) parent.get(key);
	}

	@SuppressWarnings("unchecked")
	private static List<String> strings(Map<String, Object> parent, String key) {
		return ((List<String>) parent.get(key)).stream().sorted().toList();
	}
}
