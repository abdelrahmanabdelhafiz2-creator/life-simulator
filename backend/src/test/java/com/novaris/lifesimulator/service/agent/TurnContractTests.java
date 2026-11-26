package com.novaris.lifesimulator.service.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;
import com.novaris.lifesimulator.service.decision.EngineRequirements;
import com.novaris.lifesimulator.service.simulation.SavingsGoalEvaluator;

/** Pure tests (no database, no model): the coordinated answer contract, the engine input contract and the savings evaluation. */
class TurnContractTests {

	private final ExtractionParser parser = new ExtractionParser();

	/* ---------- the coordinated answer (schema 2.0) ---------- */

	@Test
	void a_coordinated_answer_is_read_into_a_reply_and_an_extraction_checked_like_any_other() {
		ExtractionParser.ParsedTurn t = parser.parseTurn("""
				{"schemaVersion":"2.0","chatResponse":"<think>x</think>How much have you saved?",
				 "decisionUnderstanding":{"objective":"Save 20,000 EGP","decisionType":"SAVINGS_GOAL","currency":"EGP"},
				 "changes":[{"scope":"SHEET","item":null,"field":"SAVINGS_TARGET","action":"SET","value":20000,"period":null,"certainty":"CONFIRMED","isCorrection":false,"evidence":"20,000 EGP"}],
				 "missingInformation":[{"field":"OPENING_BALANCE","reason":"the starting point"}],
				 "ambiguities":[],"openConflicts":[],"clarificationQuestions":["How much have you saved?"],"readiness":"NEEDS_INFORMATION"}
				""");
		assertEquals("How much have you saved?", t.chatResponse(), "reasoning markers are removed");
		assertEquals("SAVINGS_GOAL", t.extraction().decisionType());
		assertEquals("EGP", t.extraction().currency());
		assertEquals("Save 20,000 EGP", t.extraction().objective());
		assertEquals(1, t.extraction().changes().size());
		assertEquals("OPENING_BALANCE", t.missing().get(0).field());
		assertEquals("NEEDS_INFORMATION", t.readiness());
		assertEquals(List.of("How much have you saved?"), t.clarificationQuestions());
	}

	@Test
	void an_answer_without_a_reply_or_with_another_schema_is_unusable() {
		assertThrows(AgentOutputException.class, () -> parser.parseTurn("{\"schemaVersion\":\"1.0\",\"chatResponse\":\"hi\",\"changes\":[]}"));
		assertThrows(AgentOutputException.class, () -> parser.parseTurn("{\"schemaVersion\":\"2.0\",\"chatResponse\":\"  \",\"changes\":[]}"));
		assertThrows(AgentOutputException.class, () -> parser.parseTurn("{\"schemaVersion\":\"2.0\",\"chatResponse\":\"<think>only</think>\"}"));
		assertThrows(AgentOutputException.class, () -> parser.parseTurn("plain prose"));
		assertThrows(AgentOutputException.class, () -> parser.parseTurn("{\"schemaVersion\":\"2.0\",\"chatResponse\":\"ok\",\"changes\":{}}"));
	}

	@Test
	void unknown_readiness_and_unknown_keys_are_ignored_not_trusted() {
		ExtractionParser.ParsedTurn t = parser.parseTurn("{\"schemaVersion\":\"2.0\",\"chatResponse\":\"ok\",\"readiness\":\"RUN_IT_NOW\",\"sql\":\"drop\"}");
		assertNull(t.readiness());
		assertTrue(t.extraction().problems().stream().anyMatch(p -> p.contains("sql")));
	}

	@Test
	void a_plain_text_reply_can_be_shown_but_broken_json_never_is() {
		assertEquals("Sure, tell me more.", AgentTurnProcessor.salvage("Sure, tell me more."));
		assertNull(AgentTurnProcessor.salvage("{\"schemaVersion\":\"2.0\",\"chat"));
		assertNull(AgentTurnProcessor.salvage("<think>only reasoning</think>"));
	}

	/* ---------- the engine input contract ---------- */

	@Test
	void a_savings_goal_needs_all_five_inputs_and_an_explicit_zero_counts() {
		Map<String, String> states = new java.util.HashMap<>(Map.of("SAVINGS_TARGET", "KNOWN", "HORIZON_MONTHS", "KNOWN", "MONTHLY_INFLOW", "KNOWN",
				"MONTHLY_OUTFLOW", "KNOWN"));
		var r = EngineRequirements.assess("SAVINGS_GOAL", states::get, true);
		assertEquals("NEEDS_INFORMATION", r.status());
		assertFalse(r.ready());
		assertEquals(List.of("OPENING_BALANCE"), r.missing().stream().map(m -> m.key()).toList());
		assertTrue(r.message().contains("Nothing is assumed"));

		states.put("OPENING_BALANCE", "UNKNOWN");
		assertFalse(EngineRequirements.assess("SAVINGS_GOAL", states::get, true).ready(), "\"I don't know\" is not a value");
		states.put("OPENING_BALANCE", "KNOWN");
		assertTrue(EngineRequirements.assess("SAVINGS_GOAL", states::get, true).ready());
	}

	@Test
	void a_recorded_amount_to_save_selects_the_savings_contract_even_without_a_declared_type() {
		assertEquals("SAVINGS_GOAL", EngineRequirements.contractFor(null, k -> "SAVINGS_TARGET".equals(k) ? "KNOWN" : null));
		assertEquals("GENERAL_PARTIAL", EngineRequirements.contractFor("JOB_CHANGE", k -> null));
		assertEquals("READY", EngineRequirements.assess("JOB_CHANGE", k -> null, true).status(), "other decisions run partially on what is known");
		assertEquals("NOTHING_RECORDED", EngineRequirements.assess("JOB_CHANGE", k -> null, false).status());
	}

	/* ---------- the deterministic savings evaluation ---------- */

	@Test
	void the_savings_example_is_evaluated_exactly() {
		var r = SavingsGoalEvaluator.evaluate(new BigDecimal("20000"), 10, new BigDecimal("5000"), new BigDecimal("15000"), new BigDecimal("9000"));
		assertEquals(new BigDecimal("6000.00"), r.monthlySurplus());
		assertEquals(new BigDecimal("15000.00"), r.remainingToSave());
		assertEquals(new BigDecimal("1500.00"), r.requiredMonthlySaving());
		assertEquals(new BigDecimal("65000.00"), r.projectedSavingsAtDeadline());
		assertEquals(new BigDecimal("45000.00"), r.gapAtDeadline());
		assertEquals(3, r.monthsNeeded());
		assertTrue(r.feasible());
		assertEquals(new BigDecimal("25.00"), r.surplusShareRequiredPercent());
		assertEquals(11, r.path().size());
		assertEquals(new BigDecimal("23000.00"), r.path().get(3).savings());
	}

	@Test
	void an_unreachable_goal_a_reached_goal_and_a_negative_surplus_are_reported_as_such() {
		var shortfall = SavingsGoalEvaluator.evaluate(new BigDecimal("20000"), 10, BigDecimal.ZERO, new BigDecimal("10000"), new BigDecimal("9500"));
		assertFalse(shortfall.feasible());
		assertEquals(new BigDecimal("-15000.00"), shortfall.gapAtDeadline());
		assertEquals(40, shortfall.monthsNeeded());

		var reached = SavingsGoalEvaluator.evaluate(new BigDecimal("1000"), 6, new BigDecimal("1200"), new BigDecimal("100"), new BigDecimal("100"));
		assertTrue(reached.alreadyReached());
		assertEquals(0, reached.monthsNeeded());
		assertTrue(reached.feasible());

		var negative = SavingsGoalEvaluator.evaluate(new BigDecimal("1000"), 6, BigDecimal.ZERO, new BigDecimal("100"), new BigDecimal("300"));
		assertNull(negative.monthsNeeded(), "never reachable at a negative surplus: no invented month");
		assertNull(negative.surplusShareRequiredPercent());
		assertFalse(negative.feasible());
	}

	@Test
	void the_required_monthly_saving_is_rounded_half_up_and_inputs_are_checked() {
		var r = SavingsGoalEvaluator.evaluate(new BigDecimal("1000"), 3, BigDecimal.ZERO, new BigDecimal("500"), BigDecimal.ZERO);
		assertEquals(new BigDecimal("333.33"), r.requiredMonthlySaving());
		assertThrows(IllegalArgumentException.class, () -> SavingsGoalEvaluator.evaluate(new BigDecimal("1"), 0, BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE));
		assertThrows(IllegalArgumentException.class, () -> SavingsGoalEvaluator.evaluate(new BigDecimal("1"), 3, null, BigDecimal.ONE, BigDecimal.ONE));
	}
}
