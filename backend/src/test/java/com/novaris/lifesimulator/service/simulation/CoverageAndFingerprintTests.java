package com.novaris.lifesimulator.service.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.MetricStatus;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * What the engine says it could and could not calculate (counts, never a confidence percentage), and the fingerprint that
 * tells whether a stored analysis still matches the inputs it was made from.
 */
class CoverageAndFingerprintTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static SimulationModel model(DomainConfiguration domain, String name, String capacity, String inflow, String outflow, List<Objective> objectives,
			List<Commitment> commitments) {
		return new SimulationModel(domain, name, capacity == null ? null : d(capacity), commitments, objectives, inflow == null ? null : d(inflow),
				outflow == null ? null : d(outflow), null, List.of());
	}

	private static Objective goal(String id, String hours, String cost, LocalDate date, List<String> dependsOn) {
		return new Objective(id, "Goal " + id, "MEDIUM", "PLANNING", date, hours == null ? null : d(hours), cost == null ? null : d(cost), null, dependsOn);
	}

	private static InputKnowledge knows(boolean capacity, boolean inflow, boolean outflow, boolean objectives) {
		return new InputKnowledge(capacity, inflow, outflow, false, objectives, Set.of(), Set.of(), List.of());
	}

	private static String status(DataCoverage c, String key) {
		return c.metrics().stream().filter(m -> m.key().equals(key)).findFirst().orElseThrow().status();
	}

	/* ====================== coverage ====================== */

	@Test
	void the_three_counts_add_up_to_the_number_of_metrics_and_nothing_is_a_percentage() {
		DataCoverage c = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", "40", "3000", "1800", List.of(goal("a", "10", "100", null, List.of())), List.of()),
				knows(true, true, true, true));

		assertEquals(c.metrics().size(), c.available() + c.partial() + c.unavailable());
		for (MetricStatus m : c.metrics()) {
			String text = (m.label() + " " + m.reason()).toLowerCase();
			assertFalse(text.contains("confidence"), text);
			assertFalse(text.contains("probab"), text);
			assertFalse(text.contains("%"), text);
			assertTrue(List.of("AVAILABLE", "PARTIAL", "UNAVAILABLE").contains(m.status()));
			if ("AVAILABLE".equals(m.status())) {
				assertTrue(m.needs().isEmpty(), "a figure that can be calculated needs nothing more: " + m.key());
			}
		}
	}

	@Test
	void everything_known_makes_every_core_metric_available() {
		DataCoverage c = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", "40", "3000", "1800", List.of(goal("a", "10", "100", null, List.of())), List.of()),
				knows(true, true, true, true));

		for (String key : List.of("WEEKLY_TIME_AVAILABLE", "WEEKLY_TIME_REQUIRED", "WEEKLY_TIME_BALANCE", "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE", "RESERVE_GAP",
				"OBJECTIVE_COST", "FINDING_TIME_DEFICIT", "FINDING_BUDGET", "FINDING_OBJECTIVE_BUDGET")) {
			assertEquals("AVAILABLE", status(c, key), key);
		}
		assertTrue(c.unknownInputs().isEmpty(), c.unknownInputs().toString());
	}

	@Test
	void nothing_known_makes_every_figure_and_finding_unavailable_and_lists_what_is_missing() {
		DataCoverage c = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", null, null, null, List.of(), List.of()), knows(false, false, false, false));

		assertEquals(0, c.available());
		assertEquals(0, c.partial());
		assertEquals(c.metrics().size(), c.unavailable());
		assertTrue(c.unknownInputs().containsAll(List.of("Weekly capacity", "Monthly income", "Monthly expenses")), c.unknownInputs().toString());
		for (MetricStatus m : c.metrics()) {
			if (m.key().startsWith("MONTHLY_") || m.key().startsWith("WEEKLY_TIME")) {
				assertFalse(m.reason().isBlank());
			}
		}
	}

	@Test
	void each_unavailable_figure_names_what_it_needs() {
		DataCoverage c = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", null, "3000", null, List.of(), List.of()), knows(false, true, false, false));

		MetricStatus balance = c.metrics().stream().filter(m -> m.key().equals("MONTHLY_BALANCE")).findFirst().orElseThrow();
		assertEquals("UNAVAILABLE", balance.status());
		assertEquals(List.of("Monthly expenses"), balance.needs(), "income is known, so only the expenses are missing");
		assertTrue(balance.reason().contains("not treated as zero"), balance.reason());
	}

	@Test
	void the_wording_follows_the_kind_of_subject() {
		DataCoverage company = CoverageAssessor.assess(model(DomainConfiguration.COMPANY, "T", null, null, null, List.of(), List.of()), knows(false, false, false, false));
		assertTrue(company.unknownInputs().contains("Monthly revenue"), company.unknownInputs().toString());
		assertTrue(company.unknownInputs().contains("Monthly operating costs"));
		DataCoverage platform = CoverageAssessor.assess(model(DomainConfiguration.PLATFORM, "T", null, null, null, List.of(), List.of()), knows(false, false, false, false));
		assertTrue(platform.unknownInputs().contains("Monthly running costs"), platform.unknownInputs().toString());
	}

	@Test
	void a_partly_known_goal_list_is_partial_and_names_the_goals_that_lack_a_figure() {
		InputKnowledge k = new InputKnowledge(true, true, true, false, true, Set.of("a"), Set.of("a", "b"), List.of());

		DataCoverage c = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", "40", "3000", "1800", List.of(goal("a", null, null, null, List.of()), goal("b", "5", null, null, List.of())),
				List.of()), k);

		assertEquals("PARTIAL", status(c, "WEEKLY_TIME_REQUIRED"));
		assertEquals("PARTIAL", status(c, "OBJECTIVE_COST"));
		assertEquals("PARTIAL", status(c, "FINDING_OBJECTIVE_BUDGET"));
		assertTrue(c.unknownInputs().contains("Weekly hours of: Goal a"), c.unknownInputs().toString());
		assertTrue(c.unknownInputs().contains("Cost of: Goal a, Goal b"), c.unknownInputs().toString());
		assertTrue(c.assumptions().stream().anyMatch(s -> s.contains("without a cost counts as costing 0")), c.assumptions().toString());
	}

	@Test
	void the_deadline_dependency_and_overlap_checks_are_available_only_when_there_is_something_to_check() {
		LocalDate date = LocalDate.of(2027, 1, 1);
		Commitment monday = new Commitment("c1", "Class", d("120"), 1, 540, 120, true);
		Commitment mondayToo = new Commitment("c2", "Lab", d("120"), 1, 600, 120, true);
		InputKnowledge k = knows(true, true, true, true);

		DataCoverage nothing = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", "40", "1", "1", List.of(goal("a", "5", "0", null, List.of())), List.of()), k);
		assertEquals("UNAVAILABLE", status(nothing, "FINDING_DEADLINES"));
		assertEquals("UNAVAILABLE", status(nothing, "FINDING_DEPENDENCIES"));
		assertEquals("UNAVAILABLE", status(nothing, "FINDING_SCHEDULE_OVERLAP"));

		DataCoverage all = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", "40", "1", "1",
				List.of(goal("a", "5", "0", date, List.of()), goal("b", "5", "0", date, List.of("a"))), List.of(monday, mondayToo)), k);
		assertEquals("AVAILABLE", status(all, "FINDING_DEADLINES"));
		assertEquals("AVAILABLE", status(all, "FINDING_DEPENDENCIES"));
		assertEquals("AVAILABLE", status(all, "FINDING_SCHEDULE_OVERLAP"));
	}

	@Test
	void a_missing_savings_target_is_disclosed_only_when_a_balance_exists_to_compare_it_with() {
		DataCoverage withBalance = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", null, "3000", "1800", List.of(), List.of()), knows(false, true, true, false));
		assertTrue(withBalance.assumptions().stream().anyMatch(a -> a.contains("measured against 0")));
		assertEquals("AVAILABLE", status(withBalance, "RESERVE_GAP"));

		DataCoverage withoutBalance = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", null, "3000", null, List.of(), List.of()), knows(false, true, false, false));
		assertTrue(withoutBalance.assumptions().stream().noneMatch(a -> a.contains("measured against 0")));
		assertEquals("UNAVAILABLE", status(withoutBalance, "RESERVE_GAP"));
	}

	@Test
	void shown_says_whether_a_metric_may_be_displayed_as_a_number() {
		DataCoverage c = CoverageAssessor.assess(model(DomainConfiguration.INDIVIDUAL, "T", null, "3000", null, List.of(), List.of()), knows(false, true, false, false));

		assertTrue(CoverageAssessor.shown(c, "MONTHLY_INFLOW"));
		assertFalse(CoverageAssessor.shown(c, "MONTHLY_BALANCE"));
		assertFalse(CoverageAssessor.shown(c, "NOT_A_METRIC"));
	}

	/* ====================== fingerprint ====================== */

	private static String hash(SimulationModel m, InputKnowledge k, List<Scenario> scenarios, Integer horizon, BigDecimal opening) {
		return ModelFingerprint.of(new KnownModel(m, k), scenarios, horizon, opening);
	}

	private static final SimulationModel BASE = model(DomainConfiguration.INDIVIDUAL, "Plan", "40", "3000", "1800", List.of(goal("a", "10", "100", null, List.of())), List.of());
	private static final InputKnowledge ALL = knows(true, true, true, true);

	@Test
	void the_same_inputs_always_give_the_same_fingerprint() {
		String first = hash(BASE, ALL, List.of(), null, null);

		assertEquals(first, hash(BASE, ALL, List.of(), null, null));
		assertEquals(64, first.length());
		assertTrue(first.matches("[0-9a-f]{64}"));
	}

	@Test
	void a_changed_figure_a_changed_alternative_horizon_or_opening_balance_changes_it() {
		String first = hash(BASE, ALL, List.of(), null, null);
		SimulationModel moreExpenses = model(DomainConfiguration.INDIVIDUAL, "Plan", "40", "3000", "1900", List.of(goal("a", "10", "100", null, List.of())), List.of());
		Scenario raise = new Scenario("Raise", List.of(Change.of(ChangeType.SET_MONTHLY_INFLOW, d("3300"))));

		assertNotEquals(first, hash(moreExpenses, ALL, List.of(), null, null));
		assertNotEquals(first, hash(BASE, ALL, List.of(raise), null, null));
		assertNotEquals(first, hash(BASE, ALL, List.of(), 24, null));
		assertNotEquals(first, hash(BASE, ALL, List.of(), null, d("5000")));
		assertNotEquals(hash(BASE, ALL, List.of(), 12, null), hash(BASE, ALL, List.of(), 24, null));
	}

	@Test
	void an_unknown_figure_and_a_known_zero_are_different_inputs_even_though_both_hold_zero() {
		SimulationModel noIncome = model(DomainConfiguration.INDIVIDUAL, "Plan", "40", null, "1800", List.of(), List.of());
		SimulationModel zeroIncome = model(DomainConfiguration.INDIVIDUAL, "Plan", "40", "0", "1800", List.of(), List.of());

		assertNotEquals(hash(noIncome, knows(true, false, true, false), List.of(), null, null), hash(zeroIncome, knows(true, true, true, false), List.of(), null, null),
				"supplying a zero changes what the analysis can say, so a stored analysis must become outdated");
	}

	@Test
	void the_wording_of_the_decision_is_not_an_input_of_the_calculation() {
		SimulationModel renamed = model(DomainConfiguration.INDIVIDUAL, "Should I take the job?", "40", "3000", "1800", List.of(goal("a", "10", "100", null, List.of())), List.of());

		assertEquals(hash(BASE, ALL, List.of(), null, null), hash(renamed, ALL, List.of(), null, null));
	}

	/**
	 * An alternative's one-time cost is modelled as a cost that falls due on a date worked out from the day the analysis runs
	 * (today plus the start month the person recorded). The start month is the input; the date only follows from it. A stored
	 * analysis must not turn "outdated" merely because another day has passed.
	 */
	@Test
	void a_date_that_follows_from_the_day_of_the_analysis_does_not_make_an_unchanged_analysis_outdated() {
		java.time.LocalDate monday = java.time.LocalDate.of(2026, 11, 16);
		java.time.LocalDate tuesday = monday.plusDays(1);
		Scenario ranOnMonday = new Scenario("New job", List.of(new Change(ChangeType.ADD_OBJECTIVE, null, "New job (one-time cost)", BigDecimal.ZERO, d("500"), null, monday.plusMonths(2), 2)));
		Scenario sameOnTuesday = new Scenario("New job", List.of(new Change(ChangeType.ADD_OBJECTIVE, null, "New job (one-time cost)", BigDecimal.ZERO, d("500"), null, tuesday.plusMonths(2), 2)));
		Scenario laterStart = new Scenario("New job", List.of(new Change(ChangeType.ADD_OBJECTIVE, null, "New job (one-time cost)", BigDecimal.ZERO, d("500"), null, monday.plusMonths(3), 3)));
		Scenario dearer = new Scenario("New job", List.of(new Change(ChangeType.ADD_OBJECTIVE, null, "New job (one-time cost)", BigDecimal.ZERO, d("600"), null, monday.plusMonths(2), 2)));

		assertEquals(hash(BASE, ALL, List.of(ranOnMonday), null, null), hash(BASE, ALL, List.of(sameOnTuesday), null, null));
		assertNotEquals(hash(BASE, ALL, List.of(ranOnMonday), null, null), hash(BASE, ALL, List.of(laterStart), null, null), "a changed start month is a changed input");
		assertNotEquals(hash(BASE, ALL, List.of(ranOnMonday), null, null), hash(BASE, ALL, List.of(dearer), null, null), "a changed cost is a changed input");
	}

	@Test
	void another_kind_of_subject_is_another_input() {
		SimulationModel company = model(DomainConfiguration.COMPANY, "Plan", "40", "3000", "1800", List.of(goal("a", "10", "100", null, List.of())), List.of());

		assertNotEquals(hash(BASE, ALL, List.of(), null, null), hash(company, ALL, List.of(), null, null));
	}
}
