package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.goal.GoalRequest;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationRequest;
import com.novaris.lifesimulator.dto.scenario.ScenarioModificationRequest;
import com.novaris.lifesimulator.dto.user.PreferencesRequest;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Request-level bounds and exact JSON-to-BigDecimal binding. Uses Bean Validation and Jackson directly, so no
 * Spring context and no database are involved.
 */
class ScenarioRequestValidationTests {

	private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private static <T> boolean valid(T request) {
		return VALIDATOR.validate(request).isEmpty();
	}

	private static <T> String violationPaths(T request) {
		Set<ConstraintViolation<T>> violations = VALIDATOR.validate(request);
		return violations.stream().map(v -> v.getPropertyPath().toString()).sorted().toList().toString();
	}

	/* ---------- ConflictDetectionRequest ---------- */

	@Test
	void conflict_overrides_may_all_be_omitted() {
		assertTrue(valid(new ConflictDetectionRequest(null, null, null, null, null, null)));
	}

	@Test
	void conflict_overrides_reject_negative_and_over_bound_values() {
		assertTrue(valid(new ConflictDetectionRequest(d("0.00"), d("9999.99"), d("0.00"), d("9999999999.99"), d("0.01"), LocalDate.now())));
		assertEquals("[availableWeeklyHours]", violationPaths(new ConflictDetectionRequest(d("-0.01"), null, null, null, null, null)));
		assertEquals("[goalRequiredHours]", violationPaths(new ConflictDetectionRequest(null, d("10000.00"), null, null, null, null)));
		assertEquals("[monthlyIncome]", violationPaths(new ConflictDetectionRequest(null, null, d("10000000000.00"), null, null, null)));
		assertEquals("[monthlyExpenses]", violationPaths(new ConflictDetectionRequest(null, null, null, d("-1"), null, null)));
		assertEquals("[savingsTarget]", violationPaths(new ConflictDetectionRequest(null, null, null, null, d("-0.01"), null)));
	}

	@Test
	void json_numbers_bind_to_the_exact_decimal_text() throws Exception {
		ConflictDetectionRequest request = JSON.readValue(
				"{\"availableWeeklyHours\":12,\"goalRequiredHours\":12.6,\"monthlyIncome\":1000.10,"
						+ "\"monthlyExpenses\":1234.56,\"savingsTarget\":2599.99,\"analysisDate\":\"2026-11-08\"}",
				ConflictDetectionRequest.class);
		assertEquals(0, d("12").compareTo(request.availableWeeklyHours()));
		assertEquals(d("12.6"), request.goalRequiredHours());
		assertEquals(d("1000.10"), request.monthlyIncome());
		// These values are not representable as float (1234.56f is 1234.56005859375).
		assertEquals(d("1234.56"), request.monthlyExpenses());
		assertEquals(d("2599.99"), request.savingsTarget());
		assertEquals(LocalDate.of(2026, 11, 8), request.analysisDate());
	}

	/* ---------- scenario modification and evaluation ---------- */

	@Test
	void scenario_modification_requires_a_value_within_the_money_column() {
		assertTrue(valid(new ScenarioModificationRequest("MONTHLY_INCOME", d("0.00"))));
		assertTrue(valid(new ScenarioModificationRequest("MONTHLY_INCOME", d("9999999999.99"))));
		assertTrue(valid(new ScenarioModificationRequest("MONTHLY_INCOME", d("150.456"))), "extra decimals are rounded by the service");
		assertEquals("[newValue]", violationPaths(new ScenarioModificationRequest("MONTHLY_INCOME", null)));
		assertEquals("[newValue]", violationPaths(new ScenarioModificationRequest("MONTHLY_INCOME", d("-0.01"))));
		assertEquals("[newValue]", violationPaths(new ScenarioModificationRequest("MONTHLY_INCOME", d("10000000000.00"))));
		assertEquals("[fieldName]", violationPaths(new ScenarioModificationRequest(" ", d("1.00"))));
	}

	@Test
	void scenario_modification_keeps_the_exact_decimal_from_json() throws Exception {
		ScenarioModificationRequest request = JSON.readValue(
				"{\"fieldName\":\"SAVINGS_TARGET\",\"newValue\":500.10}", ScenarioModificationRequest.class);
		assertEquals(d("500.10"), request.newValue());
	}

	@Test
	void evaluation_request_validates_every_map_value() {
		Map<String, BigDecimal> ok = new HashMap<>();
		ok.put("MONTHLY_INCOME", d("1000.10"));
		ok.put("AVAILABLE_WEEKLY_HOURS", d("10.5"));
		assertTrue(valid(new ScenarioEvaluationRequest(ok, LocalDate.now())));
		assertTrue(valid(new ScenarioEvaluationRequest(null, null)));
		assertTrue(valid(new ScenarioEvaluationRequest(Map.of(), null)));

		assertTrue(!valid(new ScenarioEvaluationRequest(Map.of("MONTHLY_INCOME", d("-1")), null)));
		assertTrue(!valid(new ScenarioEvaluationRequest(Map.of("MONTHLY_INCOME", d("10000000000.00")), null)));
		Map<String, BigDecimal> withNull = new HashMap<>();
		withNull.put("MONTHLY_INCOME", null);
		assertTrue(!valid(new ScenarioEvaluationRequest(withNull, null)));
	}

	@Test
	void evaluation_request_binds_decimals_exactly() throws Exception {
		ScenarioEvaluationRequest request = JSON.readValue(
				"{\"modifications\":{\"MONTHLY_INCOME\":1000.10,\"AVAILABLE_WEEKLY_HOURS\":10.5},\"analysisDate\":\"2026-11-08\"}",
				ScenarioEvaluationRequest.class);
		assertNotNull(request.modifications());
		assertEquals(d("1000.10"), request.modifications().get("MONTHLY_INCOME"));
		assertEquals(0, d("10.5").compareTo(request.modifications().get("AVAILABLE_WEEKLY_HOURS")));
		assertEquals(LocalDate.of(2026, 11, 8), request.analysisDate());
	}

	/* ---------- goal and preference bounds ---------- */

	private static GoalRequest goal(String hours, String budget) {
		return new GoalRequest("Goal", null, "Career", "HIGH", LocalDate.of(2027, 6, 30), d(hours), d(budget),
				"PLANNING", d("0"));
	}

	@Test
	void goal_hours_and_budget_have_upper_bounds_that_fit_the_columns() {
		assertTrue(valid(goal("168.00", "9999999999.99")));
		assertTrue(valid(goal("0.00", "0.00")));
		assertEquals("[requiredWeeklyHours]", violationPaths(goal("168.01", "0")));
		assertEquals("[requiredWeeklyHours]", violationPaths(goal("-0.01", "0")));
		assertEquals("[estimatedBudget]", violationPaths(goal("1", "10000000000.00")));
	}

	@Test
	void preferences_capacity_cannot_exceed_a_week() {
		assertTrue(valid(new PreferencesRequest("light", "English", true, d("168.00"), d("0.00"))));
		assertEquals("[weeklyCapacityHours]", violationPaths(new PreferencesRequest("light", "English", true, d("168.01"), d("0.00"))));
		assertEquals("[savingsTarget]", violationPaths(new PreferencesRequest("light", "English", true, d("40"), d("10000000000.00"))));
		assertEquals("[savingsTarget]", violationPaths(new PreferencesRequest("light", "English", true, d("40"), d("-1"))));
	}
}
