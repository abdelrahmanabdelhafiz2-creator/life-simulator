package com.novaris.lifesimulator.service.simulation;

import static com.novaris.lifesimulator.service.simulation.Models.TODAY;
import static com.novaris.lifesimulator.service.simulation.Models.d;
import static com.novaris.lifesimulator.service.simulation.Models.individual;
import static com.novaris.lifesimulator.service.simulation.Models.model;
import static com.novaris.lifesimulator.service.simulation.Models.objective;
import static com.novaris.lifesimulator.service.simulation.Models.types;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Metrics;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.ScenarioOutcome;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SimulationResult;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;

/** The universal engine on hand-derived numbers. Pure: no Spring, no database. */
class SimulationEngineTests {

	/** capacity 40, committed 25 => available 15; goals need 10 + 8 = 18 => balance -3; money 3000 - 1800 = 1200. */
	private static SimulationModel base() {
		return individual("40", "25", "3000", "1800", "500",
				objective("A", "HIGH", "PLANNING", "2027-06-30", "10", "600"),
				objective("B", "HIGH", "IN_PROGRESS", "2027-03-01", "8", "400"));
	}

	private static SimulationResult run(SimulationModel m, Scenario... scenarios) {
		return SimulationEngine.simulate(m, List.of(scenarios), TODAY);
	}

	@Test
	void baseline_metrics_are_exact() {
		Metrics b = run(base()).baseline();
		assertEquals(d("40.00"), b.weeklyCapacity());
		assertEquals(d("25.00"), b.committed());
		assertEquals(d("15.00"), b.available());
		assertEquals(d("18.00"), b.required());
		assertEquals(d("-3.00"), b.timeBalance());
		assertEquals(d("18.00"), b.highPriorityRequired());
		assertEquals(d("1200.00"), b.monthlyBalance());
		assertEquals(d("700.00"), b.reserveGap());
		assertEquals(d("1000.00"), b.activeObjectiveCost());
		assertEquals(2, b.activeObjectiveCount());
		assertEquals(2, b.conflictCount());
	}

	@Test
	void baseline_findings_are_the_time_deficit_and_the_competing_priorities() {
		assertEquals(List.of("TIME_DEFICIT", "COMPETING_PRIORITIES"), types(run(base()).baselineConflicts()));
	}

	@Test
	void a_scenario_resolves_conflicts_and_reports_exact_deltas() {
		SimulationResult result = run(base(), new Scenario("More capacity", List.of(Change.of(ChangeType.SET_CAPACITY, d("50")))));
		ScenarioOutcome s = result.scenarios().get(0);
		assertEquals(d("25.00"), s.metrics().available());
		assertEquals(d("7.00"), s.metrics().timeBalance());
		assertEquals(d("10.00"), s.deltas().timeBalance());
		assertEquals(d("10.00"), s.deltas().available());
		assertEquals(0, s.metrics().conflictCount());
		assertEquals(-2, s.deltas().conflictCount());
		assertEquals(List.of("TIME_DEFICIT", "COMPETING_PRIORITIES"), types(s.resolvedConflicts()));
		assertTrue(s.addedConflicts().isEmpty());
	}

	@Test
	void a_scenario_can_introduce_new_conflicts() {
		SimulationResult result = run(base(), new Scenario("Lose income", List.of(Change.of(ChangeType.SET_MONTHLY_INFLOW, d("1500")))));
		ScenarioOutcome s = result.scenarios().get(0);
		assertEquals(d("-300.00"), s.metrics().monthlyBalance());
		assertEquals(d("-1500.00"), s.deltas().monthlyBalance());
		assertEquals(List.of("BUDGET_CONSTRAINT", "GOAL_BUDGET_EXCEEDS_AVAILABLE"), types(s.addedConflicts()));
		assertEquals(4, s.metrics().conflictCount());
	}

	@Test
	void the_stored_model_is_never_modified_by_a_scenario() {
		SimulationModel m = base();
		run(m, new Scenario("Anything", List.of(Change.of(ChangeType.SET_CAPACITY, d("99")), Change.of(ChangeType.SET_MONTHLY_INFLOW, d("1")))));
		assertEquals(d("40.00"), m.capacity());
		assertEquals(d("3000.00"), m.monthlyInflow());
	}

	@Test
	void percent_changes_are_exact_decimals_and_never_negative() {
		SimulationModel m = individual("40", null, "1000.10", "1800.00", "0");
		SimulationModel lower = ChangeApplier.apply(m, List.of(Change.of(ChangeType.SCALE_INFLOW_PERCENT, d("-10"))), TODAY).model();
		assertEquals(d("900.09"), lower.monthlyInflow());
		SimulationModel gone = ChangeApplier.apply(m, List.of(Change.of(ChangeType.SCALE_OUTFLOW_PERCENT, d("-100"))), TODAY).model();
		assertEquals(d("0.00"), gone.monthlyOutflow());
		SimulationModel up = ChangeApplier.apply(m, List.of(Change.of(ChangeType.SCALE_OUTFLOW_PERCENT, d("12.5"))), TODAY).model();
		assertEquals(d("2025.00"), up.monthlyOutflow());
	}

	@Test
	void the_same_input_always_gives_the_same_result() {
		Scenario s = new Scenario("S", List.of(Change.of(ChangeType.SCALE_OUTFLOW_PERCENT, d("-10"))));
		assertEquals(run(base(), s), run(base(), s));
	}

	@Test
	void exact_equality_of_available_and_required_hours_is_not_a_deficit() {
		SimulationModel equal = individual("10", null, "0", "0", "0", objective("A", "LOW", "PLANNING", null, "10", "0"));
		assertFalse(types(SimulationEngine.conflicts(equal, TODAY)).contains("TIME_DEFICIT"));
		SimulationModel over = individual("10", null, "0", "0", "0", objective("A", "LOW", "PLANNING", null, "10.01", "0"));
		assertTrue(types(SimulationEngine.conflicts(over, TODAY)).contains("TIME_DEFICIT"));
	}

	@Test
	void the_three_entity_kinds_share_one_engine_and_differ_only_in_wording() {
		var objectives = new SimulationModel.Objective[] {
				objective("A", "HIGH", "PLANNING", "2027-06-30", "10", "600"),
				objective("B", "HIGH", "PLANNING", "2027-06-30", "8", "400")};
		SimulationResult person = run(model(DomainConfiguration.INDIVIDUAL, "40", "25", "3000", "1800", "500", objectives));
		SimulationResult company = run(model(DomainConfiguration.COMPANY, "40", "25", "3000", "1800", "500", objectives));
		SimulationResult platform = run(model(DomainConfiguration.PLATFORM, "40", "25", "3000", "1800", "500", objectives));

		assertEquals(person.baseline(), company.baseline());
		assertEquals(person.baseline(), platform.baseline());
		assertEquals(types(person.baselineConflicts()), types(company.baselineConflicts()));
		assertTrue(person.baselineConflicts().get(0).explanation().startsWith("Your goals require"));
		assertTrue(company.baselineConflicts().get(0).explanation().startsWith("Your objectives require"));
		assertTrue(platform.baselineConflicts().get(0).explanation().startsWith("Your initiatives require"));
		assertEquals("INDIVIDUAL", person.entityKind());
		assertEquals("COMPANY", company.entityKind());
		assertEquals("PLATFORM", platform.entityKind());
	}

	@Test
	void an_empty_entity_runs_with_zero_figures_and_says_so() {
		SimulationResult result = run(individual("0", null, "0", "0", "0"));
		assertEquals(d("0.00"), result.baseline().timeBalance());
		assertEquals(0, result.baseline().conflictCount());
		assertTrue(result.warnings().stream().anyMatch(w -> w.contains("no data")));
	}

	@Test
	void a_change_without_a_matching_target_is_reported_not_silently_dropped() {
		Scenario s = new Scenario("Ghost", List.of(Change.targeted(ChangeType.REMOVE_OBJECTIVE, "does not exist", null)));
		SimulationResult result = run(base(), s);
		assertEquals(result.baseline().conflictCount(), result.scenarios().get(0).metrics().conflictCount());
		assertTrue(result.scenarios().get(0).warnings().get(0).contains("was not applied"));
		assertTrue(result.warnings().get(0).startsWith("Ghost:"));
	}

	@Test
	void objectives_and_commitments_can_be_added_removed_postponed_and_completed() {
		SimulationModel m = base();
		SimulationModel withNew = ChangeApplier.apply(m, List.of(new Change(ChangeType.ADD_OBJECTIVE, null, "Launch", d("5"), d("250"), "LOW", LocalDate.of(2027, 1, 1), 0)), TODAY).model();
		assertEquals(3, withNew.objectives().size());
		assertEquals(d("23.00"), withNew.requiredHours());

		SimulationModel removed = ChangeApplier.apply(m, List.of(Change.targeted(ChangeType.REMOVE_OBJECTIVE, "objective a", null)), TODAY).model();
		assertEquals(1, removed.objectives().size());
		assertEquals(d("8.00"), removed.requiredHours());

		SimulationModel done = ChangeApplier.apply(m, List.of(Change.targeted(ChangeType.COMPLETE_OBJECTIVE, "B", null)), TODAY).model();
		assertEquals(d("10.00"), done.requiredHours());
		assertEquals(d("600.00"), done.activeObjectiveCost());

		SimulationModel postponed = ChangeApplier.apply(m, List.of(Change.targeted(ChangeType.POSTPONE_OBJECTIVE_MONTHS, "A", d("3"))), TODAY).model();
		assertEquals(LocalDate.of(2027, 9, 30), postponed.objectives().get(0).targetDate());

		SimulationModel commit = ChangeApplier.apply(m, List.of(new Change(ChangeType.ADD_COMMITMENT, null, "Night shift", d("6"), null, null, null, 0)), TODAY).model();
		assertEquals(d("31.00"), commit.committedHours());
		assertEquals(d("9.00"), commit.availableHours());
	}

	@Test
	void removing_an_objective_releases_the_ones_that_waited_for_it() {
		SimulationModel m = individual("40", null, "0", "0", "0",
				objective("A", "MEDIUM", "PLANNING", "2027-06-30", "1", "0"),
				objective("B", "MEDIUM", "IN_PROGRESS", "2027-07-30", "1", "0", "0", "A"));
		assertEquals(List.of("GOAL_DEPENDENCY"), types(SimulationEngine.conflicts(m, TODAY)));
		SimulationModel released = ChangeApplier.apply(m, List.of(Change.targeted(ChangeType.REMOVE_OBJECTIVE, "A", null)), TODAY).model();
		assertTrue(SimulationEngine.conflicts(released, TODAY).isEmpty());
	}

	/* ---------- the individual rules ---------- */

	@Test
	void a_passed_deadline_is_reported_unless_the_objective_is_completed() {
		SimulationModel late = individual("40", null, "0", "0", "0", objective("A", "LOW", "PLANNING", "2026-11-13", "1", "0"));
		assertEquals(List.of("PAST_DEADLINE"), types(SimulationEngine.conflicts(late, TODAY)));
		SimulationModel done = individual("40", null, "0", "0", "0", objective("A", "LOW", "COMPLETED", "2026-11-13", "1", "0"));
		assertTrue(SimulationEngine.conflicts(done, TODAY).isEmpty());
		SimulationModel today = individual("40", null, "0", "0", "0", objective("A", "LOW", "PLANNING", "2026-11-14", "1", "0"));
		assertTrue(SimulationEngine.conflicts(today, TODAY).isEmpty(), "a deadline that is today has not passed");
	}

	@Test
	void a_dependency_conflict_is_high_when_the_dates_are_inverted_and_medium_when_only_in_progress() {
		SimulationModel inverted = individual("40", null, "0", "0", "0",
				objective("A", "MEDIUM", "PLANNING", "2027-08-01", "1", "0"),
				objective("B", "MEDIUM", "PLANNING", "2027-02-01", "1", "0", "0", "A"));
		ConflictResponse c = SimulationEngine.conflicts(inverted, TODAY).get(0);
		assertEquals("GOAL_DEPENDENCY", c.type());
		assertEquals("HIGH", c.severity());

		SimulationModel running = individual("40", null, "0", "0", "0",
				objective("A", "MEDIUM", "PLANNING", "2027-02-01", "1", "0"),
				objective("B", "MEDIUM", "IN_PROGRESS", "2027-08-01", "1", "0", "0", "A"));
		assertEquals("MEDIUM", SimulationEngine.conflicts(running, TODAY).get(0).severity());
	}

	@Test
	void overlapping_fixed_commitments_are_reported_and_touching_ones_are_not() {
		SimulationModel m = new SimulationModel(DomainConfiguration.INDIVIDUAL, "p", d("40"),
				List.of(new Commitment("e1", "Class", d("120"), 1, 9 * 60, 120, true),
						new Commitment("e2", "Gym", d("60"), 1, 10 * 60, 60, true),
						new Commitment("e3", "Lunch", d("60"), 1, 11 * 60, 60, true)),
				List.of(), d("0"), d("0"), d("0"), List.of());
		List<ConflictResponse> found = SimulationEngine.conflicts(m, TODAY);
		assertEquals(1, found.size());
		assertEquals("SCHEDULE_OVERLAP", found.get(0).type());
		assertTrue(found.get(0).explanation().contains("Class") && found.get(0).explanation().contains("Gym"));
	}

	@Test
	void a_budget_below_the_reserve_target_is_reported_with_the_domain_wording() {
		SimulationModel company = model(DomainConfiguration.COMPANY, "100", null, "1000", "900", "500");
		ConflictResponse c = SimulationEngine.conflicts(company, TODAY).get(0);
		assertEquals("BUDGET_CONSTRAINT", c.type());
		assertTrue(c.explanation().contains("cash reserve target"), c.explanation());
		assertTrue(c.suggestedSolution().contains("operating costs"));
	}
}
