package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.service.PlanningCalculator.Inputs;
import com.novaris.lifesimulator.service.PlanningCalculator.Snapshot;

/** Pure tests of the canonical formulas. No Spring, no mocks, no database. */
class PlanningCalculatorTests {

	private final User owner = PlanningTestData.user(UUID.randomUUID(), "calc@example.test");

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private static void assertDecimal(String expected, BigDecimal actual) {
		assertEquals(0, d(expected).compareTo(actual), "expected " + expected + " but was " + actual);
		assertEquals(2, actual.scale(), "published values use scale 2 but " + actual + " has scale " + actual.scale());
	}

	/* ---------- recurrence ---------- */

	@Test
	void recurrence_factors_follow_the_approved_values() {
		assertEquals(0, BigDecimal.ONE.compareTo(PlanningCalculator.recurrenceFactor("WEEKLY")));
		assertEquals(0, d("0.5").compareTo(PlanningCalculator.recurrenceFactor("BIWEEKLY")));
		assertEquals(0, d("0.2307692308").compareTo(PlanningCalculator.recurrenceFactor("MONTHLY")));
		assertEquals(0, BigDecimal.ZERO.compareTo(PlanningCalculator.recurrenceFactor("ONCE")));
	}

	@Test
	void unknown_or_null_recurrence_falls_back_to_weekly() {
		assertEquals(0, BigDecimal.ONE.compareTo(PlanningCalculator.recurrenceFactor(null)));
		assertEquals(0, BigDecimal.ONE.compareTo(PlanningCalculator.recurrenceFactor("FORTNIGHTLY")));
	}

	/* ---------- committed hours ---------- */

	@Test
	void committed_hours_cover_every_recurrence_cancelled_and_completed_events() {
		List<ScheduleEvent> events = List.of(
				PlanningTestData.event(owner, 1, "08:00", 60, "WEEKLY"),
				PlanningTestData.event(owner, 2, "08:00", 90, "BIWEEKLY"),
				PlanningTestData.event(owner, 3, "08:00", 240, "MONTHLY"),
				PlanningTestData.event(owner, 4, "08:00", 120, "ONCE"),
				PlanningTestData.event(owner, 5, "08:00", 600, "WEEKLY", "FLEXIBLE", "CANCELLED"),
				PlanningTestData.event(owner, 6, "08:00", 30, "WEEKLY", "FLEXIBLE", "COMPLETED"));
		// 60 + 45 + 55.384615392 + 0 + 0 + 30 = 190.384615392 minutes = 3.1730769 hours
		assertDecimal("3.17", PlanningCalculator.committedWeeklyHours(events));
	}

	@Test
	void cancelled_events_contribute_nothing_and_completed_events_still_count() {
		ScheduleEvent cancelled = PlanningTestData.event(owner, 1, "08:00", 600, "WEEKLY", "FLEXIBLE", "CANCELLED");
		ScheduleEvent completed = PlanningTestData.event(owner, 1, "08:00", 120, "WEEKLY", "FLEXIBLE", "COMPLETED");
		assertDecimal("0.00", PlanningCalculator.committedWeeklyHours(List.of(cancelled)));
		assertDecimal("2.00", PlanningCalculator.committedWeeklyHours(List.of(completed)));
	}

	@Test
	void committed_hours_of_1626_minutes_are_exactly_27_10() {
		List<ScheduleEvent> events = new ArrayList<>();
		for (int day = 1; day <= 5; day++) {
			events.add(PlanningTestData.event(owner, day, "08:00", 300, "WEEKLY"));
		}
		events.add(PlanningTestData.event(owner, 6, "10:00", 126, "WEEKLY"));
		assertDecimal("27.10", PlanningCalculator.committedWeeklyHours(events));
	}

	@Test
	void committed_hours_do_not_depend_on_event_order() {
		List<ScheduleEvent> events = new ArrayList<>(List.of(
				PlanningTestData.event(owner, 1, "08:00", 75, "MONTHLY"),
				PlanningTestData.event(owner, 2, "08:00", 45, "BIWEEKLY"),
				PlanningTestData.event(owner, 3, "08:00", 125, "WEEKLY"),
				PlanningTestData.event(owner, 4, "08:00", 15, "MONTHLY"),
				PlanningTestData.event(owner, 5, "08:00", 333, "WEEKLY"),
				PlanningTestData.event(owner, 6, "08:00", 17, "BIWEEKLY"),
				PlanningTestData.event(owner, 0, "08:00", 99, "MONTHLY"),
				PlanningTestData.event(owner, 1, "12:00", 41, "WEEKLY")));
		BigDecimal forward = PlanningCalculator.committedWeeklyHours(events);
		Collections.reverse(events);
		BigDecimal reversed = PlanningCalculator.committedWeeklyHours(events);
		Collections.rotate(events, 3);
		BigDecimal rotated = PlanningCalculator.committedWeeklyHours(events);
		assertEquals(forward, reversed);
		assertEquals(forward, rotated);
	}

	@Test
	void committed_hours_round_half_up_once_at_the_end() {
		// 15 minutes every two weeks = 7.5 minutes = 0.125 h -> 0.13 (HALF_UP)
		assertDecimal("0.13", PlanningCalculator.committedWeeklyHours(List.of(
				PlanningTestData.event(owner, 1, "08:00", 15, "BIWEEKLY"))));
		// 45 minutes every two weeks = 22.5 minutes = 0.375 h -> 0.38
		assertDecimal("0.38", PlanningCalculator.committedWeeklyHours(List.of(
				PlanningTestData.event(owner, 1, "08:00", 45, "BIWEEKLY"))));
		// Two events of 0.125 h each are summed before rounding: 0.25, not 0.13 + 0.13.
		assertDecimal("0.25", PlanningCalculator.committedWeeklyHours(List.of(
				PlanningTestData.event(owner, 1, "08:00", 15, "BIWEEKLY"),
				PlanningTestData.event(owner, 2, "08:00", 15, "BIWEEKLY"))));
	}

	@Test
	void committed_hours_tolerate_missing_data() {
		assertDecimal("0.00", PlanningCalculator.committedWeeklyHours(null));
		assertDecimal("0.00", PlanningCalculator.committedWeeklyHours(List.of()));
		ScheduleEvent noDuration = PlanningTestData.event(owner, 1, "08:00", null, "WEEKLY", "FLEXIBLE", "SCHEDULED");
		assertDecimal("0.00", PlanningCalculator.committedWeeklyHours(List.of(noDuration)));
		ScheduleEvent noRecurrence = PlanningTestData.event(owner, 1, "08:00", 60, null, "FLEXIBLE", "SCHEDULED");
		assertDecimal("1.00", PlanningCalculator.committedWeeklyHours(List.of(noRecurrence)));
	}

	/* ---------- available, required, balance ---------- */

	@Test
	void available_hours_are_clamped_at_zero_and_never_negative() {
		assertDecimal("12.90", PlanningCalculator.availableWeeklyHours(d("12.90"), d("0.00")));
		assertDecimal("0.00", PlanningCalculator.availableWeeklyHours(d("10.00"), d("12.00")));
		assertDecimal("0.00", PlanningCalculator.availableWeeklyHours(d("10.00"), d("10.00")));
		assertDecimal("0.00", PlanningCalculator.availableWeeklyHours(null, null));
	}

	@Test
	void required_hours_keep_decimals_and_apply_goal_status_rules() {
		List<LifeGoal> goals = List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "10.00"),
				PlanningTestData.goal(owner, "MEDIUM", "PLANNING", "2.60"),
				PlanningTestData.goal(owner, "LOW", "ON_HOLD", "3.00"),
				PlanningTestData.goal(owner, "HIGH", "COMPLETED", "9.00"));
		// 10.00 + 2.60 + 3.00 (ON_HOLD counts) and the COMPLETED goal is excluded
		assertDecimal("15.60", PlanningCalculator.requiredWeeklyHours(goals));
	}

	@Test
	void required_hours_are_not_truncated_per_goal() {
		List<LifeGoal> goals = List.of(
				PlanningTestData.goal(owner, "LOW", "PLANNING", "0.90"),
				PlanningTestData.goal(owner, "LOW", "PLANNING", "0.90"),
				PlanningTestData.goal(owner, "LOW", "PLANNING", "0.90"));
		assertDecimal("2.70", PlanningCalculator.requiredWeeklyHours(goals));
	}

	@Test
	void missing_goal_hours_count_as_zero() {
		LifeGoal goal = PlanningTestData.goal(owner, "T", "HIGH", "IN_PROGRESS", null, null, null);
		assertDecimal("0.00", PlanningCalculator.requiredWeeklyHours(List.of(goal)));
		assertDecimal("0.00", PlanningCalculator.activeGoalBudget(List.of(goal)));
		assertDecimal("0.00", PlanningCalculator.requiredWeeklyHours(null));
	}

	@Test
	void high_priority_hours_include_on_hold_exclude_completed_and_never_exceed_required() {
		List<LifeGoal> goals = List.of(
				PlanningTestData.goal(owner, "HIGH", "ON_HOLD", "3.00"),
				PlanningTestData.goal(owner, "MEDIUM", "IN_PROGRESS", "5.00"),
				PlanningTestData.goal(owner, "HIGH", "COMPLETED", "9.00"));
		assertDecimal("3.00", PlanningCalculator.highPriorityRequiredHours(goals));
		assertDecimal("8.00", PlanningCalculator.requiredWeeklyHours(goals));
		assertEquals(1, PlanningCalculator.activeHighPriorityGoalCount(goals));
		assertTrue(PlanningCalculator.highPriorityRequiredHours(goals)
				.compareTo(PlanningCalculator.requiredWeeklyHours(goals)) <= 0);
	}

	@Test
	void weekly_balance_for_the_reconstructed_fx_ls01_fixture_is_plus_0_30() {
		List<LifeGoal> goals = List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "10.00"),
				PlanningTestData.goal(owner, "MEDIUM", "PLANNING", "2.60"));
		BigDecimal available = PlanningCalculator.availableWeeklyHours(d("12.90"), PlanningCalculator.committedWeeklyHours(List.of()));
		BigDecimal required = PlanningCalculator.requiredWeeklyHours(goals);
		assertDecimal("12.90", available);
		assertDecimal("12.60", required);
		assertDecimal("0.30", PlanningCalculator.weeklyTimeBalance(available, required));
		assertFalse(PlanningCalculator.isTimeDeficit(available, required));
	}

	@Test
	void time_deficit_is_decided_on_exact_hundredths() {
		assertFalse(PlanningCalculator.isTimeDeficit(d("12.60"), d("12.60")));
		assertTrue(PlanningCalculator.isTimeDeficit(d("12.60"), d("12.61")));
		assertFalse(PlanningCalculator.isTimeDeficit(d("12.61"), d("12.60")));
		assertFalse(PlanningCalculator.isTimeDeficit(d("0.00"), d("0.00")));
		assertDecimal("-0.01", PlanningCalculator.weeklyTimeBalance(d("12.60"), d("12.61")));
	}

	/* ---------- money ---------- */

	@Test
	void active_goal_budget_counts_only_planning_and_in_progress() {
		List<LifeGoal> goals = List.of(
				PlanningTestData.goal(owner, "g1", "MEDIUM", "PLANNING", "0.00", "400.00", null),
				PlanningTestData.goal(owner, "g2", "MEDIUM", "IN_PROGRESS", "0.00", "150.25", null),
				PlanningTestData.goal(owner, "g3", "MEDIUM", "ON_HOLD", "0.00", "999.00", null),
				PlanningTestData.goal(owner, "g4", "MEDIUM", "COMPLETED", "0.00", "888.00", null));
		assertDecimal("550.25", PlanningCalculator.activeGoalBudget(goals));
	}

	@Test
	void savings_and_goal_budget_comparisons_are_exact_at_the_boundary() {
		BigDecimal balance = PlanningCalculator.monthlyBalance(d("1000.10"), d("500.00"));
		assertDecimal("500.10", balance);
		assertDecimal("0.00", PlanningCalculator.savingsGap(balance, d("500.10")));
		assertFalse(PlanningCalculator.isBudgetConstraint(balance, d("500.10")));
		assertTrue(PlanningCalculator.isBudgetConstraint(d("500.09"), d("500.10")));
		assertDecimal("-0.01", PlanningCalculator.savingsGap(d("500.09"), d("500.10")));

		assertFalse(PlanningCalculator.goalBudgetExceedsBalance(d("2599.99"), d("2599.99")));
		assertTrue(PlanningCalculator.goalBudgetExceedsBalance(d("2600.00"), d("2599.99")));
		// The approved current rule compares the whole cost with one month of balance.
		assertTrue(PlanningCalculator.goalBudgetExceedsBalance(d("900.00"), d("300.00")));
	}

	@Test
	void negative_balances_and_zero_values_are_handled() {
		assertDecimal("-300.00", PlanningCalculator.monthlyBalance(d("200.00"), d("500.00")));
		assertTrue(PlanningCalculator.isBudgetConstraint(d("-300.00"), d("0.00")));
		assertFalse(PlanningCalculator.isBudgetConstraint(d("0.00"), d("0.00")));
		assertFalse(PlanningCalculator.goalBudgetExceedsBalance(d("0.00"), d("0.00")));
		assertTrue(PlanningCalculator.goalBudgetExceedsBalance(d("0.01"), d("-5.00")));
		// Goals that cost nothing cannot exceed a balance, even a negative one.
		assertFalse(PlanningCalculator.goalBudgetExceedsBalance(d("0.00"), d("-5.00")));
	}

	/* ---------- formatting ---------- */

	@Test
	void hours_format_without_trailing_zeros() {
		assertEquals("12.6", PlanningCalculator.formatHours(d("12.60")));
		assertEquals("12", PlanningCalculator.formatHours(d("12.00")));
		assertEquals("0.3", PlanningCalculator.formatHours(d("0.30")));
		assertEquals("100", PlanningCalculator.formatHours(d("100.00")));
		assertEquals("0", PlanningCalculator.formatHours(d("0.00")));
		assertEquals("12.35", PlanningCalculator.formatHours(d("12.345")));
	}

	@Test
	void money_formats_with_two_decimals() {
		// No currency symbol: amounts carry no currency, so server text must not present them as dollars.
		assertEquals("500.10", PlanningCalculator.formatMoney(d("500.1")));
		assertEquals("0.00", PlanningCalculator.formatMoney(null));
		assertEquals("1234.50", PlanningCalculator.formatMoney(d("1234.5")));
	}

	/* ---------- Inputs and Snapshot ---------- */

	@Test
	void inputs_normalise_scale_and_apply_only_non_null_overrides() {
		Inputs base = new Inputs(d("12.9"), d("12.6"), d("1000.1"), d("500"), d("0"));
		assertDecimal("12.90", base.availableWeeklyHours());
		assertDecimal("500.00", base.monthlyExpenses());
		Inputs changed = base.withOverrides(null, d("5"), null, d("900.005"), null);
		assertDecimal("12.90", changed.availableWeeklyHours());
		assertDecimal("5.00", changed.requiredGoalHours());
		assertDecimal("900.01", changed.monthlyExpenses());
		assertNotEquals(base, changed);
		assertEquals(base, base.withOverrides(null, null, null, null, null));
		assertEquals(base, base.withOverrides(d("12.90"), d("12.60"), d("1000.10"), d("500.00"), d("0.00")));
	}

	@Test
	void inputs_derive_balance_and_gap_exactly() {
		Inputs inputs = new Inputs(d("12.00"), d("12.60"), d("1000.10"), d("500.00"), d("500.10"));
		assertDecimal("-0.60", inputs.weeklyTimeBalance());
		assertDecimal("500.10", inputs.monthlyBalance());
		assertDecimal("0.00", inputs.savingsGap());
	}

	@Test
	void snapshot_derives_baseline_inputs_from_stored_data_and_is_immutable() {
		List<ScheduleEvent> events = new ArrayList<>(List.of(PlanningTestData.event(owner, 1, "08:00", 300, "WEEKLY")));
		List<LifeGoal> goals = new ArrayList<>(List.of(
				PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "10.00"),
				PlanningTestData.goal(owner, "MEDIUM", "PLANNING", "2.60")));
		Snapshot snapshot = new Snapshot(events, goals, List.of(), d("20"), d("800"), d("600"), d("350"));
		Inputs baseline = snapshot.baselineInputs();
		assertDecimal("5.00", snapshot.committedWeeklyHours());
		assertDecimal("15.00", baseline.availableWeeklyHours());
		assertDecimal("12.60", baseline.requiredGoalHours());
		assertDecimal("800.00", baseline.monthlyIncome());
		assertDecimal("10.00", snapshot.highPriorityRequiredHours());
		assertEquals(1, snapshot.activeHighPriorityGoalCount());

		// Later changes to the caller's lists must not alter the snapshot.
		goals.add(PlanningTestData.goal(owner, "HIGH", "IN_PROGRESS", "50.00"));
		events.clear();
		assertDecimal("12.60", snapshot.requiredGoalHours());
		assertDecimal("5.00", snapshot.committedWeeklyHours());
		assertThrows(UnsupportedOperationException.class, () -> snapshot.goals().clear());
	}

	@Test
	void snapshot_tolerates_null_collections() {
		Snapshot snapshot = new Snapshot(null, null, null, null, null, null, null);
		assertDecimal("0.00", snapshot.availableWeeklyHours());
		assertDecimal("0.00", snapshot.requiredGoalHours());
		assertEquals(0, snapshot.activeHighPriorityGoalCount());
	}
}
