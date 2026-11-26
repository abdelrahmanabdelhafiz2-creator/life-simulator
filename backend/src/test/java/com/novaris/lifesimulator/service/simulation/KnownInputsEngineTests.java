package com.novaris.lifesimulator.service.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.PrioritizationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SimulationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryResult;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * What the engine does with inputs that were never supplied. The earlier engine could only hold numbers, so an unknown
 * value silently counted as zero and produced a surplus, a deficit or a projection that nobody had stated. Here every
 * unknown stays unknown: the figure is absent (never 0), the finding is not evaluated, and the coverage says which is which.
 * Pure unit tests: no database, no AI, no clock (today is a parameter).
 */
class KnownInputsEngineTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static SimulationModel model(DomainConfiguration domain, String capacity, String inflow, String outflow, String reserve, List<Objective> objectives) {
		return new SimulationModel(domain, "Test", capacity == null ? null : d(capacity), List.of(), objectives, inflow == null ? null : d(inflow),
				outflow == null ? null : d(outflow), reserve == null ? null : d(reserve), List.of());
	}

	private static Objective goal(String id, String hours, String cost, String priority, LocalDate date) {
		return new Objective(id, "Goal " + id, priority, "PLANNING", date, hours == null ? null : d(hours), cost == null ? null : d(cost), null, List.of());
	}

	private static InputKnowledge knowledge(boolean capacity, boolean inflow, boolean outflow, boolean reserve, boolean objectives, Set<String> hoursUnknown,
			Set<String> costUnknown) {
		return new InputKnowledge(capacity, inflow, outflow, reserve, objectives, hoursUnknown, costUnknown, List.of());
	}

	private static String status(DataCoverage c, String key) {
		return c.metrics().stream().filter(m -> m.key().equals(key)).findFirst().orElseThrow().status();
	}

	private static List<String> types(List<ConflictResponse> conflicts) {
		return conflicts.stream().map(ConflictResponse::type).toList();
	}

	/* ====================== money ====================== */

	@Test
	void expenses_alone_give_no_balance_no_reserve_gap_and_no_budget_finding() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, "1800", null, List.of()),
				knowledge(false, false, true, false, false, Set.of(), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertEquals(d("1800.00"), r.baseline().monthlyOutflow());
		assertNull(r.baseline().monthlyInflow(), "income was never supplied: it is not 0");
		assertNull(r.baseline().monthlyBalance());
		assertNull(r.baseline().reserveGap());
		assertEquals(List.of(), types(r.baselineConflicts()), "1800 of expenses against an unknown income is not a budget constraint");
		assertEquals("AVAILABLE", status(r.coverage(), "MONTHLY_OUTFLOW"));
		assertEquals("UNAVAILABLE", status(r.coverage(), "MONTHLY_INFLOW"));
		assertEquals("UNAVAILABLE", status(r.coverage(), "MONTHLY_BALANCE"));
		assertEquals("UNAVAILABLE", status(r.coverage(), "FINDING_BUDGET"));
		assertTrue(r.coverage().unknownInputs().contains("Monthly income"), r.coverage().unknownInputs().toString());
	}

	@Test
	void income_alone_gives_no_balance_no_surplus_and_no_budget_finding() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, "3200", null, null, List.of()),
				knowledge(false, true, false, false, false, Set.of(), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertEquals(d("3200.00"), r.baseline().monthlyInflow());
		assertNull(r.baseline().monthlyOutflow());
		assertNull(r.baseline().monthlyBalance(), "3200 minus an unknown is unknown, not a surplus of 3200");
		assertNull(r.baseline().reserveGap());
		assertEquals(List.of(), types(r.baselineConflicts()));
	}

	@Test
	void an_explicit_zero_income_is_a_known_value_and_gives_a_real_negative_balance() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, "0", "1800", null, List.of()),
				knowledge(false, true, true, false, false, Set.of(), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertEquals(d("0.00"), r.baseline().monthlyInflow());
		assertEquals(d("-1800.00"), r.baseline().monthlyBalance());
		assertTrue(types(r.baselineConflicts()).contains("BUDGET_CONSTRAINT"), types(r.baselineConflicts()).toString());
		assertEquals("AVAILABLE", status(r.coverage(), "MONTHLY_BALANCE"));
	}

	@Test
	void an_unknown_savings_target_is_measured_against_zero_and_the_result_says_so() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, "3000", "1800", null, List.of()),
				knowledge(false, true, true, false, false, Set.of(), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertEquals(d("1200.00"), r.baseline().monthlyBalance());
		assertNull(r.baseline().reserveTarget(), "no savings target was supplied");
		assertEquals(d("1200.00"), r.baseline().reserveGap());
		assertTrue(r.coverage().assumptions().stream().anyMatch(a -> a.contains("measured against 0")), r.coverage().assumptions().toString());
	}

	/* ====================== time and objectives ====================== */

	@Test
	void a_capacity_alone_gives_the_available_hours_but_no_time_balance() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, "40", null, null, null, List.of()),
				knowledge(true, false, false, false, false, Set.of(), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertEquals(d("40.00"), r.baseline().available());
		assertNull(r.baseline().required(), "no goal is recorded, so what they need is unknown");
		assertNull(r.baseline().timeBalance(), "a free week is not a surplus nobody asked for");
		assertEquals("UNAVAILABLE", status(r.coverage(), "WEEKLY_TIME_BALANCE"));
	}

	@Test
	void an_objective_alone_in_a_company_creates_no_time_deficit() {
		Objective launch = goal("launch", null, "20000", "HIGH", null);
		KnownModel known = new KnownModel(model(DomainConfiguration.COMPANY, null, null, null, null, List.of(launch)),
				knowledge(false, false, false, false, true, Set.of("launch"), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertFalse(types(r.baselineConflicts()).contains("TIME_DEFICIT"));
		assertNull(r.baseline().timeBalance());
		assertNull(r.baseline().available(), "the company's capacity was never given");
		assertEquals("PARTIAL", status(r.coverage(), "WEEKLY_TIME_REQUIRED"), "the objective exists but its hours are unknown: a lower bound");
		assertEquals("AVAILABLE", status(r.coverage(), "OBJECTIVE_COST"));
		assertTrue(r.coverage().unknownInputs().stream().anyMatch(u -> u.startsWith("Weekly hours of: Goal launch")), r.coverage().unknownInputs().toString());
	}

	@Test
	void objectives_without_hours_are_a_lower_bound_and_can_never_raise_or_clear_a_deficit() {
		Objective a = goal("a", null, "0", "MEDIUM", null);
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, "40", null, null, null, List.of(a)),
				knowledge(true, false, false, false, true, Set.of("a"), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		assertEquals(d("0.00"), r.baseline().required(), "a lower bound: at least 0");
		assertEquals("PARTIAL", status(r.coverage(), "WEEKLY_TIME_REQUIRED"));
		assertEquals("PARTIAL", status(r.coverage(), "WEEKLY_TIME_BALANCE"));
		assertEquals("PARTIAL", status(r.coverage(), "FINDING_TIME_DEFICIT"), "a shortfall can be confirmed but not ruled out");
		assertTrue(r.coverage().assumptions().stream().anyMatch(s -> s.contains("counts as needing 0 hours")), r.coverage().assumptions().toString());
	}

	@Test
	void a_shortfall_that_is_certain_even_with_unknown_hours_is_reported_as_at_least() {
		Objective known20 = goal("a", "20", "0", "MEDIUM", null);
		Objective unknown = goal("b", null, "0", "MEDIUM", null);
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, "10", null, null, null, List.of(known20, unknown)),
				knowledge(true, false, false, false, true, Set.of("b"), Set.of()));

		SimulationResult r = SimulationEngine.simulate(known, List.of(), TODAY);

		ConflictResponse deficit = r.baselineConflicts().stream().filter(c -> c.type().equals("TIME_DEFICIT")).findFirst().orElseThrow();
		assertTrue(deficit.explanation().contains("at least"), deficit.explanation());
	}

	/* ====================== scenarios ====================== */

	@Test
	void a_scenario_that_sets_an_unknown_figure_makes_it_known_but_the_difference_to_an_unknown_is_not_a_number() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, "1800", null, List.of()),
				knowledge(false, false, true, false, false, Set.of(), Set.of()));
		Scenario newJob = new Scenario("New job", List.of(Change.of(ChangeType.SET_MONTHLY_INFLOW, d("4000"))));

		SimulationResult r = SimulationEngine.simulate(known, List.of(newJob), TODAY);

		assertNull(r.baseline().monthlyBalance());
		assertEquals(d("2200.00"), r.scenarios().get(0).metrics().monthlyBalance());
		assertNull(r.scenarios().get(0).deltas().monthlyBalance(), "a change from an unknown to a number is not a number");
		assertEquals(d("0.00"), r.scenarios().get(0).deltas().monthlyOutflow(), "the expenses are known on both sides, so their difference is a real 0");
	}

	@Test
	void a_relative_change_to_an_unknown_figure_does_not_invent_a_base_and_says_why() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, "1800", null, List.of()),
				knowledge(false, false, true, false, false, Set.of(), Set.of()));
		Scenario raise = new Scenario("Raise", List.of(Change.of(ChangeType.ADD_MONTHLY_INFLOW, d("500"))));

		SimulationResult r = SimulationEngine.simulate(known, List.of(raise), TODAY);

		assertNull(r.scenarios().get(0).metrics().monthlyBalance(), "500 on top of an unknown income is unknown");
		assertNull(r.scenarios().get(0).metrics().monthlyInflow());
		assertTrue(r.scenarios().get(0).warnings().stream().anyMatch(w -> w.contains("not known")), r.scenarios().get(0).warnings().toString());
	}

	@Test
	void full_knowledge_behaves_exactly_as_the_engine_did_before_knowledge_existed() {
		SimulationModel m = model(DomainConfiguration.INDIVIDUAL, "40", "3000", "1800", "500", List.of(goal("a", "30", "100", "HIGH", null)));

		SimulationResult viaKnown = SimulationEngine.simulate(KnownModel.full(m), List.of(), TODAY);
		SimulationResult legacy = SimulationEngine.simulate(m, List.of(), TODAY);

		assertEquals(legacy.baseline(), viaKnown.baseline());
		assertEquals(d("1200.00"), viaKnown.baseline().monthlyBalance());
		assertEquals(d("10.00"), viaKnown.baseline().timeBalance());
		assertEquals(d("700.00"), viaKnown.baseline().reserveGap());
	}

	/* ====================== long term ====================== */

	@Test
	void a_projection_of_unknown_money_has_no_balance_in_any_month() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, "1800", null, List.of()),
				knowledge(false, false, true, false, false, Set.of(), Set.of()));

		TrajectoryResult t = TrajectoryProjector.project(known, List.of(), 6, null, TODAY);

		assertFalse(TrajectoryProjector.hasAnyFigure(t), "nothing can be projected from expenses alone");
		for (var p : t.periods()) {
			assertNull(p.monthlyBalance());
			assertNull(p.cashBalance());
			assertNull(p.fundedBalance());
			assertNull(p.timeBalance());
		}
	}

	@Test
	void an_opening_balance_alone_is_shown_for_month_zero_and_never_grown_by_an_unknown_income() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, "1800", null, List.of()),
				knowledge(false, false, true, false, false, Set.of(), Set.of()));

		TrajectoryResult t = TrajectoryProjector.project(known, List.of(), 3, d("5000"), TODAY);

		assertEquals(d("5000.00"), t.periods().get(0).cashBalance(), "the opening balance the person gave");
		assertNull(t.periods().get(1).cashBalance());
		assertNull(t.periods().get(3).cashBalance());
		assertFalse(t.openingBalanceAssumed());
	}

	@Test
	void a_projection_of_known_money_adds_the_balance_every_month_from_the_opening_balance() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, "3000", "1800", null, List.of()),
				knowledge(false, true, true, false, false, Set.of(), Set.of()));

		TrajectoryResult t = TrajectoryProjector.project(known, List.of(), 3, d("1000"), TODAY);

		assertEquals(d("1000.00"), t.periods().get(0).cashBalance());
		assertEquals(d("2200.00"), t.periods().get(1).cashBalance());
		assertEquals(d("3400.00"), t.periods().get(2).cashBalance());
		assertEquals(d("4600.00"), t.periods().get(3).cashBalance());
		assertEquals(d("1200.00"), t.periods().get(2).monthlyBalance());
	}

	@Test
	void a_projection_of_time_alone_has_a_time_balance_and_no_money() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, "40", null, null, null, List.of(goal("a", "10", "0", "MEDIUM", null))),
				knowledge(true, false, false, false, true, Set.of(), Set.of()));

		TrajectoryResult t = TrajectoryProjector.project(known, List.of(), 2, null, TODAY);

		assertTrue(TrajectoryProjector.hasAnyFigure(t));
		for (var p : t.periods()) {
			assertEquals(d("30.00"), p.timeBalance());
			assertNull(p.monthlyBalance());
			assertNull(p.cashBalance());
		}
	}

	/* ====================== risk and priorities ====================== */

	@Test
	void a_risk_analysis_of_unknown_money_and_time_has_nothing_to_vary() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, "1800", null, List.of()),
				knowledge(false, false, true, false, false, Set.of(), Set.of()));

		RiskResult r = RiskAnalyzer.analyze(known, RiskAnalyzer.DEFAULT_PERCENTS, List.of(), RiskAnalyzer.DEFAULT_SAMPLES, RiskAnalyzer.DEFAULT_SEED, TODAY);

		assertTrue(r.sensitivity().isEmpty(), "a balance cannot move when it is not known: " + r.sensitivity());
		assertTrue(r.margins().isEmpty());
		assertNotNull(r.warnings());
	}

	@Test
	void goals_are_only_ordered_when_neither_the_capacity_nor_a_funding_limit_is_known() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, null, null, null, null,
				List.of(goal("a", "5", "0", "HIGH", null), goal("b", "5", "0", "LOW", null))),
				knowledge(false, false, false, false, true, Set.of(), Set.of()));

		PrioritizationResult r = GoalPrioritizer.prioritize(known, null, TODAY);

		assertEquals("SCORE_ORDER_ONLY", r.method());
		assertNull(r.selectedHours(), "nothing was selected against a limit");
		assertNull(r.selectedCost());
		assertNull(r.availableHours());
		assertEquals("Goal a", r.objectives().get(0).name());
		for (var o : r.objectives()) {
			assertEquals("RANKED", o.decision(), "no goal is called PURSUE_NOW or DEFER without a limit to compare with");
		}
	}

	@Test
	void goals_are_selected_against_a_capacity_that_is_known() {
		KnownModel known = new KnownModel(model(DomainConfiguration.INDIVIDUAL, "10", null, null, null,
				List.of(goal("a", "8", "0", "HIGH", null), goal("b", "8", "0", "LOW", null))),
				knowledge(true, false, false, false, true, Set.of(), Set.of()));

		PrioritizationResult r = GoalPrioritizer.prioritize(known, null, TODAY);

		assertEquals("EXACT_SEARCH", r.method());
		assertEquals(d("8.00"), r.selectedHours());
		assertEquals("PURSUE_NOW", r.objectives().get(0).decision());
		assertEquals("DEFER", r.objectives().get(1).decision());
	}
}
