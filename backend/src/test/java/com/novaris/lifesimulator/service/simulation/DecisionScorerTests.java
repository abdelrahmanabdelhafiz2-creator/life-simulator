package com.novaris.lifesimulator.service.simulation;

import static com.novaris.lifesimulator.service.simulation.Models.TODAY;
import static com.novaris.lifesimulator.service.simulation.Models.d;
import static com.novaris.lifesimulator.service.simulation.Models.individual;
import static com.novaris.lifesimulator.service.simulation.Models.objective;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.AlternativeScore;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DecisionComparison;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;

/**
 * Base plan: capacity 40, committed 25 (15 free), one 10 h HIGH objective => time +5; money 3000 - 1800 = +1200.
 * "Extra work": +10 committed hours, +400 income => time -5, money +1600, TIME_DEFICIT (1 conflict).
 * "Cut costs": outflow 1500 => time +5, money +1500, no conflict.
 * Raw (time, money, conflicts): base (5, 1200, 0), extra (-5, 1600, 1), cut (5, 1500, 0).
 */
class DecisionScorerTests {

	private static SimulationModel base() {
		return individual("40", "25", "3000", "1800", "500", objective("A", "HIGH", "PLANNING", "2027-06-30", "10", "0"));
	}

	private static Scenario extraWork() {
		return new Scenario("Extra work", List.of(new Change(ChangeType.ADD_COMMITMENT, null, "Night shift", d("10"), null, null, null, 0),
				Change.of(ChangeType.ADD_MONTHLY_INFLOW, d("400"))));
	}

	private static Scenario cutCosts() {
		return new Scenario("Cut costs", List.of(Change.of(ChangeType.SET_MONTHLY_OUTFLOW, d("1500"))));
	}

	private static AlternativeScore find(DecisionComparison c, String name) {
		return c.ranking().stream().filter(a -> a.name().equals(name)).findFirst().orElseThrow();
	}

	@Test
	void equal_weights_give_the_hand_computed_scores_and_ranking() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY);

		assertEquals(List.of("Cut costs", DecisionScorer.BASELINE_NAME, "Extra work"), c.ranking().stream().map(AlternativeScore::name).toList());
		assertEquals(d("0.9167"), find(c, "Cut costs").totalScore()); // 0.3333 + 0.75 x 0.3333 + 0.3334 = 0.916675
		assertEquals(d("0.6667"), find(c, DecisionScorer.BASELINE_NAME).totalScore()); // 0.3333 + 0 + 0.3334
		assertEquals(d("0.3333"), find(c, "Extra work").totalScore()); // 0 + 0.3333 + 0
		assertEquals("Cut costs", c.highestScoring());
		assertEquals(List.of(1, 2, 3), c.ranking().stream().map(AlternativeScore::rank).toList());
	}

	@Test
	void default_weights_are_equal_sum_to_exactly_one_and_are_disclosed() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(cutCosts()), null, TODAY);
		BigDecimal sum = c.weights().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		assertEquals(0, sum.compareTo(BigDecimal.ONE));
		assertTrue(c.assumptions().get(0).startsWith("No weights were given"));
	}

	@Test
	void every_contribution_is_shown_and_adds_up_to_the_total() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY);
		for (AlternativeScore a : c.ranking()) {
			BigDecimal sum = a.criteria().stream().map(x -> x.contribution()).reduce(BigDecimal.ZERO, BigDecimal::add);
			assertTrue(sum.subtract(a.totalScore()).abs().compareTo(d("0.0003")) <= 0, a.name() + " " + sum + " vs " + a.totalScore());
			assertEquals(3, a.criteria().size());
		}
		AlternativeScore extra = find(c, "Extra work");
		assertEquals(d("-5.00"), extra.criteria().get(0).rawValue());
		assertEquals(d("1600.00"), extra.criteria().get(1).rawValue());
		assertEquals(d("1"), extra.criteria().get(2).rawValue());
	}

	@Test
	void new_and_resolved_conflict_types_are_listed_per_alternative() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY);
		assertEquals(List.of("TIME_DEFICIT"), find(c, "Extra work").newConflictTypes());
		assertTrue(find(c, "Cut costs").newConflictTypes().isEmpty());
	}

	@Test
	void the_best_alternative_per_criterion_is_reported() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY);
		assertEquals("Extra work", c.bestPerCriterion().get(DecisionScorer.MONTHLY_BALANCE));
		assertEquals(DecisionScorer.BASELINE_NAME, c.bestPerCriterion().get(DecisionScorer.TIME_BALANCE), "ties keep the first (current plan)");
		assertEquals(DecisionScorer.BASELINE_NAME, c.bestPerCriterion().get(DecisionScorer.CONFLICT_COUNT));
	}

	@Test
	void trade_offs_name_what_a_lower_ranked_alternative_does_better() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY);
		assertTrue(c.tradeOffs().stream().anyMatch(t -> t.contains("\"Extra work\" is better than \"Cut costs\" on MONTHLY_BALANCE")
				&& t.contains("but worse on")), c.tradeOffs().toString());
	}

	@Test
	void a_stable_ranking_survives_dropping_or_doubling_every_criterion() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY);
		assertTrue(c.rankingStable(), c.rankingChangesWhen().toString());
		assertTrue(c.rankingChangesWhen().isEmpty());
	}

	@Test
	void user_weights_can_change_the_winner_and_the_instability_is_reported() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()),
				Map.of(DecisionScorer.MONTHLY_BALANCE, d("0.9"), DecisionScorer.TIME_BALANCE, d("0.05"), DecisionScorer.CONFLICT_COUNT, d("0.05")), TODAY);
		assertEquals("Extra work", c.highestScoring());
		assertFalse(c.rankingStable());
		// Ignoring MONTHLY_BALANCE leaves a tie between the current plan and "Cut costs"; the tie-break is the name.
		assertTrue(c.rankingChangesWhen().stream().anyMatch(s -> s.contains("MONTHLY_BALANCE were ignored") && s.contains("instead of \"Extra work\"")),
				c.rankingChangesWhen().toString());
		assertTrue(c.assumptions().get(0).contains("normalized"));
	}

	@Test
	void weights_are_normalized_and_all_zero_weights_fall_back_to_equal() {
		var w = DecisionScorer.normalizeWeights(Map.of(DecisionScorer.TIME_BALANCE, d("2"), DecisionScorer.MONTHLY_BALANCE, d("1"), DecisionScorer.CONFLICT_COUNT, d("1")));
		assertEquals(d("0.5000"), w.get(DecisionScorer.TIME_BALANCE));
		assertEquals(d("0.2500"), w.get(DecisionScorer.MONTHLY_BALANCE));
		assertEquals(d("0.2500"), w.get(DecisionScorer.CONFLICT_COUNT));
		var zero = DecisionScorer.normalizeWeights(Map.of(DecisionScorer.TIME_BALANCE, d("0")));
		assertEquals(0, zero.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(BigDecimal.ONE));
	}

	@Test
	void with_no_alternative_only_the_current_plan_is_evaluated_and_the_result_says_so() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(), null, TODAY);
		assertEquals(1, c.ranking().size());
		assertTrue(c.warnings().get(0).contains("Add at least one alternative"));
	}

	@Test
	void when_every_alternative_is_equal_nobody_wins_by_accident() {
		Scenario same = new Scenario("Same", List.of());
		DecisionComparison c = DecisionScorer.compare(base(), List.of(same), null, TODAY);
		assertEquals(c.ranking().get(0).totalScore(), c.ranking().get(1).totalScore());
	}

	/*
	 * Catalog criteria. Raw values (reserve gap = monthly balance - reserve target 500):
	 *   reserve gap:    base 700, extra 1100, cut 1000      (higher is better)
	 *   monthly outflow: base 1800, extra 1800, cut 1500    (lower is better)
	 */
	@Test
	void criteria_are_chosen_from_the_catalog_by_giving_them_a_weight() {
		DecisionComparison c = DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()),
				Map.of(DecisionScorer.RESERVE_GAP, d("1"), DecisionScorer.MONTHLY_OUTFLOW, d("1")), TODAY);

		assertEquals(List.of(DecisionScorer.RESERVE_GAP, DecisionScorer.MONTHLY_OUTFLOW), List.copyOf(c.weights().keySet()), "only the chosen criteria count");
		assertEquals(d("0.5000"), c.weights().get(DecisionScorer.RESERVE_GAP));
		assertEquals(List.of("Cut costs", "Extra work", DecisionScorer.BASELINE_NAME), c.ranking().stream().map(AlternativeScore::name).toList());
		assertEquals(d("0.8750"), find(c, "Cut costs").totalScore()); // 0.5 x 0.75 + 0.5 x 1
		assertEquals(d("0.5000"), find(c, "Extra work").totalScore()); // 0.5 x 1 + 0.5 x 0
		assertEquals(d("0.0000"), find(c, DecisionScorer.BASELINE_NAME).totalScore());
		for (AlternativeScore a : c.ranking()) {
			assertEquals(2, a.criteria().size());
		}
		assertEquals("Extra work", c.bestPerCriterion().get(DecisionScorer.RESERVE_GAP));
		assertEquals("Cut costs", c.bestPerCriterion().get(DecisionScorer.MONTHLY_OUTFLOW));
		assertEquals(d("1100.00"), find(c, "Extra work").criteria().get(0).rawValue());
		assertTrue(c.assumptions().get(0).contains("Criteria used: RESERVE_GAP, MONTHLY_OUTFLOW"), c.assumptions().get(0));
	}

	@Test
	void each_catalog_criterion_has_its_documented_direction() {
		assertTrue(DecisionScorer.lowerIsBetter(DecisionScorer.CONFLICT_COUNT));
		assertTrue(DecisionScorer.lowerIsBetter(DecisionScorer.REQUIRED_HOURS));
		assertTrue(DecisionScorer.lowerIsBetter(DecisionScorer.MONTHLY_OUTFLOW));
		for (String higher : List.of(DecisionScorer.TIME_BALANCE, DecisionScorer.MONTHLY_BALANCE, DecisionScorer.RESERVE_GAP, DecisionScorer.AVAILABLE_HOURS,
				DecisionScorer.MONTHLY_INFLOW)) {
			assertFalse(DecisionScorer.lowerIsBetter(higher), higher);
		}
		assertEquals(8, DecisionScorer.CATALOG.size());
		assertTrue(DecisionScorer.CATALOG.containsAll(DecisionScorer.CRITERIA));
	}

	@Test
	void fewer_required_hours_win_and_more_available_hours_win() {
		Scenario lighter = new Scenario("Lighter goal", List.of(Change.targeted(ChangeType.SET_OBJECTIVE_HOURS, "A", d("4"))));
		DecisionComparison byRequired = DecisionScorer.compare(base(), List.of(lighter), Map.of(DecisionScorer.REQUIRED_HOURS, d("3")), TODAY);
		assertEquals("Lighter goal", byRequired.highestScoring());
		assertEquals(d("1.0000"), find(byRequired, "Lighter goal").totalScore());
		assertEquals(d("0.0000"), find(byRequired, DecisionScorer.BASELINE_NAME).totalScore());
		assertTrue(byRequired.rankingStable(), "a single criterion cannot be ignored, so nothing can flip");

		DecisionComparison byAvailable = DecisionScorer.compare(base(), List.of(extraWork()), Map.of(DecisionScorer.AVAILABLE_HOURS, d("1")), TODAY);
		assertEquals(DecisionScorer.BASELINE_NAME, byAvailable.highestScoring()); // 15 free hours against 5
		assertEquals(d("0.0000"), find(byAvailable, "Extra work").totalScore());
	}

	@Test
	void unknown_or_zero_weights_never_leave_nothing_to_rank_by() {
		DecisionComparison unknown = DecisionScorer.compare(base(), List.of(cutCosts()), Map.of("NOT_A_CRITERION", d("1")), TODAY);
		assertEquals(DecisionScorer.CRITERIA, List.copyOf(unknown.weights().keySet()));
		assertTrue(unknown.assumptions().get(0).startsWith("No weights were given"));
		BigDecimal sum = unknown.weights().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		assertEquals(0, sum.compareTo(BigDecimal.ONE));
	}

	@Test
	void the_comparison_is_deterministic() {
		assertEquals(DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY),
				DecisionScorer.compare(base(), List.of(extraWork(), cutCosts()), null, TODAY));
	}
}
