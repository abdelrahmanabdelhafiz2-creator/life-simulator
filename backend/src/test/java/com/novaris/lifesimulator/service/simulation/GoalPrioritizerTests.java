package com.novaris.lifesimulator.service.simulation;

import static com.novaris.lifesimulator.service.simulation.Models.TODAY;
import static com.novaris.lifesimulator.service.simulation.Models.d;
import static com.novaris.lifesimulator.service.simulation.Models.individual;
import static com.novaris.lifesimulator.service.simulation.Models.objective;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.PrioritizationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RankedObjective;

/**
 * Hand-derived scores (today = 2026-11-14):
 * A HIGH, due 2026-12-01 (17 days, urgency 3): 30 + 15 + 0 = 45.00
 * B MEDIUM, due 2027-02-01 (79 days, urgency 2), 40 percent done: 20 + 10 + 2 = 32.00
 * C LOW, no date: 10 + 0 + 0 = 10.00
 */
class GoalPrioritizerTests {

	private static SimulationModel.Objective a() { return objective("A", "HIGH", "PLANNING", "2026-12-01", "10", "500"); }
	private static SimulationModel.Objective b() { return objective("B", "MEDIUM", "PLANNING", "2027-02-01", "8", "200", "40"); }
	private static SimulationModel.Objective c() { return objective("C", "LOW", "PLANNING", null, "5", "0"); }

	private static RankedObjective find(PrioritizationResult r, String id) {
		return r.objectives().stream().filter(o -> o.id().equals(id)).findFirst().orElseThrow();
	}

	@Test
	void scores_follow_the_published_formula() {
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0", a(), b(), c()), null, TODAY);
		assertEquals(d("45.00"), find(r, "A").score());
		assertEquals(d("32.00"), find(r, "B").score());
		assertEquals(d("10.00"), find(r, "C").score());
	}

	@Test
	void a_passed_deadline_is_the_most_urgent() {
		var late = objective("L", "LOW", "PLANNING", "2026-11-01", "1", "0");
		assertEquals(d("30.00"), GoalPrioritizer.score(late, TODAY)); // 10 + 5*4
	}

	@Test
	void the_best_combination_within_the_hours_is_selected() {
		// 20 hours available: A+B+C = 23 does not fit; A+B = 18 (77) beats A+C = 15 (55) and B+C = 13 (42).
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0", a(), b(), c()), null, TODAY);
		assertEquals("EXACT_SEARCH", r.method());
		assertEquals("PURSUE_NOW", find(r, "A").decision());
		assertEquals("PURSUE_NOW", find(r, "B").decision());
		assertEquals("DEFER", find(r, "C").decision());
		assertEquals(d("18.00"), r.selectedHours());
		assertEquals(d("77.00"), r.selectedScore());
		assertEquals(d("700.00"), r.selectedCost());
		assertTrue(find(r, "C").reason().contains("2 h/week"), find(r, "C").reason());
		assertEquals(List.of("A", "B", "C"), r.objectives().stream().map(RankedObjective::id).toList());
		assertEquals(List.of(1, 2, 3), r.objectives().stream().map(RankedObjective::rank).toList());
	}

	@Test
	void the_funding_limit_changes_the_selection() {
		// With $600: A+B costs 700 and does not fit; A+C = 500 (score 55) beats B+C = 200 (42) and A alone (45).
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0", a(), b(), c()), d("600"), TODAY);
		assertEquals("PURSUE_NOW", find(r, "A").decision());
		assertEquals("PURSUE_NOW", find(r, "C").decision());
		assertEquals("DEFER", find(r, "B").decision());
		assertEquals(d("600.00"), r.fundingLimit());
		assertEquals("Funding limit provided by you.", r.fundingBasis());
	}

	@Test
	void without_a_funding_limit_the_assumption_is_stated() {
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0", a(), b(), c()), null, TODAY);
		assertEquals(d("12000.00"), r.fundingLimit());
		assertTrue(r.fundingBasis().startsWith("Assumed: 12 months"));
	}

	@Test
	void a_prerequisite_must_be_selected_with_the_objective_that_needs_it() {
		var dependent = objective("B", "MEDIUM", "PLANNING", "2027-02-01", "8", "200", "40", "C");
		// 11 hours: B needs C (13 h together) so B cannot be chosen; A alone (45) is the best.
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("11", null, "1000", "0", "0", a(), dependent, c()), null, TODAY);
		assertEquals("PURSUE_NOW", find(r, "A").decision());
		assertEquals("BLOCKED", find(r, "B").decision());
		assertTrue(find(r, "B").reason().contains("Objective C"), find(r, "B").reason());
		// No selected objective may depend on one that is not selected.
		for (RankedObjective o : r.objectives()) {
			if (o.decision().equals("PURSUE_NOW") && o.id().equals("B")) {
				assertEquals("PURSUE_NOW", find(r, "C").decision());
			}
		}
	}

	@Test
	void a_selected_objective_always_brings_its_prerequisite() {
		var dependent = objective("B", "HIGH", "PLANNING", "2026-12-01", "4", "0", "0", "C");
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0", dependent, c()), null, TODAY);
		assertEquals("PURSUE_NOW", find(r, "B").decision());
		assertEquals("PURSUE_NOW", find(r, "C").decision());
	}

	@Test
	void completed_objectives_are_listed_but_never_selected() {
		var done = objective("D", "HIGH", "COMPLETED", "2026-12-01", "50", "0");
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0", a(), done), null, TODAY);
		assertEquals("COMPLETED", find(r, "D").decision());
		assertEquals(d("10.00"), r.selectedHours());
	}

	@Test
	void when_no_effort_is_available_nothing_is_selected_and_the_result_says_why() {
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("10", "10", "1000", "0", "0", a()), null, TODAY);
		assertEquals("DEFER", find(r, "A").decision());
		assertTrue(r.warnings().get(0).contains("No weekly effort"));
	}

	@Test
	void the_selection_is_deterministic() {
		SimulationModel m = individual("20", null, "1000", "0", "0", a(), b(), c());
		assertEquals(GoalPrioritizer.prioritize(m, null, TODAY), GoalPrioritizer.prioritize(m, null, TODAY));
	}

	@Test
	void above_the_exact_limit_a_greedy_pass_is_used_and_labelled() {
		List<SimulationModel.Objective> many = new ArrayList<>();
		for (int i = 0; i < 16; i++) {
			many.add(objective("O" + String.format("%02d", i), i % 3 == 0 ? "HIGH" : "LOW", "PLANNING", null, "1", "0"));
		}
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("5", null, "1000", "0", "0", many.toArray(new SimulationModel.Objective[0])), null, TODAY);
		assertEquals("GREEDY_BY_SCORE", r.method());
		assertEquals(d("5.00"), r.selectedHours());
		assertTrue(r.assumptions().stream().anyMatch(s -> s.contains("may not be the exact optimum")));
		// The highest-scoring objectives (the HIGH ones) come first.
		assertEquals("PURSUE_NOW", find(r, "O00").decision());
	}

	@Test
	void no_active_objectives_is_a_result_with_a_warning() {
		PrioritizationResult r = GoalPrioritizer.prioritize(individual("20", null, "1000", "0", "0"), null, TODAY);
		assertTrue(r.objectives().isEmpty());
		assertTrue(r.warnings().get(0).contains("no active objectives"));
	}
}
