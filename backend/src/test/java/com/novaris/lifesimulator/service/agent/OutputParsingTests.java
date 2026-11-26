package com.novaris.lifesimulator.service.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentTurn;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;

/** Strict parsing of what a model answers: shape, versions, sizes, unknown keys, and noisy wrappers. */
class OutputParsingTests {

	private final AgentOutputParser parser = new AgentOutputParser();

	private static String turn(String extra) {
		return "{\"schemaVersion\":\"1.0\",\"reply\":\"Hello\"" + extra + "}";
	}

	private static String plan(String stepsJson, String extra) {
		return "{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"capability\":\"PERSONAL_DECISION_SIMULATION\",\"steps\":" + stepsJson + extra + "}";
	}

	/* ---------- extracting the JSON ---------- */

	@Test
	void json_is_found_inside_prose_code_fences_and_reasoning_blocks() {
		String core = "{\"a\":\"} not the end {\",\"b\":{\"c\":1}}";
		assertEquals(core, AgentJson.extractObject("Sure! Here you go:\n```json\n" + core + "\n```\nAnything else?"));
		assertEquals(core, AgentJson.extractObject("<think>I should answer {with} braces</think>\n" + core));
		assertEquals("{\"x\":\"a\\\"}\"}", AgentJson.extractObject("{\"x\":\"a\\\"}\"} trailing"));
	}

	@ParameterizedTest
	@ValueSource(strings = {"", "   ", "no json here", "{\"unterminated\": ", "[1,2,3]"})
	void text_without_a_complete_json_object_is_rejected(String reply) {
		assertThrows(AgentOutputException.class, () -> AgentJson.parseObject(reply));
	}

	@Test
	void decimals_are_read_exactly() {
		var node = AgentJson.parseObject("{\"amount\":1200.10,\"big\":12345678901234567890.12}");
		assertEquals(new java.math.BigDecimal("1200.10"), node.get("amount").decimalValue());
		assertEquals(new java.math.BigDecimal("12345678901234567890.12"), node.get("big").decimalValue());
	}

	/* ---------- conversation turn ---------- */

	@Test
	void a_valid_turn_is_parsed_with_its_operations_and_questions() {
		AgentTurn t = parser.parseTurn(turn(",\"operations\":[{\"op\":\"CREATE_GOAL\",\"certainty\":\"confirmed\",\"evidence\":\"q\",\"fields\":{\"title\":\"X\"}}],"
				+ "\"questions\":[{\"field\":\"targetDate\",\"severity\":\"required\",\"question\":\"By when?\"}],\"readyToAnalyze\":true")).turn();
		assertEquals("Hello", t.reply());
		assertEquals("CREATE_GOAL", t.operations().get(0).op());
		assertEquals("X", t.operations().get(0).fields().get("title").asString());
		assertEquals("REQUIRED", t.questions().get(0).severity());
		assertTrue(t.readyToAnalyze());
	}

	@Test
	void a_turn_with_only_a_reply_is_valid() {
		AgentTurn t = parser.parseTurn(turn("")).turn();
		assertTrue(t.operations().isEmpty());
		assertFalse(t.readyToAnalyze());
	}

	@Test
	void a_turn_that_breaks_the_schema_is_rejected() {
		for (String bad : new String[] {
				"{\"reply\":\"no version\"}",
				"{\"schemaVersion\":\"2.0\",\"reply\":\"x\"}",
				"{\"schemaVersion\":1.0,\"reply\":\"x\"}",
				"{\"schemaVersion\":\"1.0\"}",
				turn(",\"operations\":{}"),
				turn(",\"operations\":[\"CREATE_GOAL\"]"),
				turn(",\"operations\":[{\"certainty\":\"CONFIRMED\"}]"),
				turn(",\"operations\":[{\"op\":\"CREATE_GOAL\",\"fields\":[1]}]"),
				turn(",\"questions\":[{\"severity\":\"MAYBE\",\"question\":\"x\"}]"),
				"{\"schemaVersion\":\"1.0\",\"reply\":" + "\"" + "x".repeat(4001) + "\"}"}) {
			assertThrows(AgentOutputException.class, () -> parser.parseTurn(bad), bad.length() > 120 ? "oversize reply" : bad);
		}
	}

	@Test
	void too_many_operations_are_rejected() {
		String op = "{\"op\":\"CREATE_GOAL\",\"fields\":{}}";
		String ops = String.join(",", java.util.Collections.nCopies(13, op));
		assertThrows(AgentOutputException.class, () -> parser.parseTurn(turn(",\"operations\":[" + ops + "]")));
	}

	@Test
	void unknown_top_level_keys_are_reported_as_warnings_and_dropped() {
		var parsed = parser.parseTurn(turn(",\"sql\":\"drop table users\",\"tool\":\"rm\""));
		assertEquals(2, parsed.warnings().size());
		assertFalse(parsed.turn().toString().contains("drop table"));
	}

	/* ---------- analysis plan ---------- */

	@Test
	void a_valid_plan_is_parsed() {
		AgentPlan p = parser.parsePlan(plan("[{\"tool\":\"get_entity_summary\",\"args\":{}},{\"tool\":\"run_simulation\"}]",
				",\"assumptions\":[\"a\"],\"missingInformation\":[{\"field\":\"f\",\"severity\":\"OPTIONAL\",\"question\":\"q\"}],\"clarification\":\"Which?\",\"expectedOutputs\":[\"o\"]")).plan();
		assertEquals(2, p.steps().size());
		assertTrue(p.steps().get(1).args().isObject(), "missing args become an empty object");
		assertEquals("Which?", p.clarification());
		assertEquals("OPTIONAL", p.missingInformation().get(0).severity());
	}

	@Test
	void a_plan_that_breaks_the_schema_is_rejected() {
		for (String bad : new String[] {
				plan("{}", ""),
				plan("[1]", ""),
				plan("[{\"args\":{}}]", ""),
				plan("[{\"tool\":\"x\",\"args\":[1]}]", ""),
				plan("[{\"tool\":7}]", ""),
				plan("[]", ",\"assumptions\":\"text\""),
				plan("[]", ",\"assumptions\":[1]"),
				"{\"schemaVersion\":\"1.0\",\"capability\":\"X\",\"steps\":[]}",
				"{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"steps\":[]}",
				plan("[" + String.join(",", java.util.Collections.nCopies(9, "{\"tool\":\"get_entity_summary\"}")) + "]", "")}) {
			assertThrows(AgentOutputException.class, () -> parser.parsePlan(bad), bad);
		}
	}

	/* ---------- explanation ---------- */

	@Test
	void a_valid_narrative_is_parsed_and_an_incomplete_one_is_not() {
		var n = parser.parseNarrative("{\"summary\":\"All good.\",\"keyFindings\":[\"one\"],\"recommendations\":[],\"followUpQuestions\":[\"?\"]}").narrative();
		assertEquals("All good.", n.summary());
		assertEquals(1, n.keyFindings().size());
		assertTrue(n.limitations().isEmpty());
		assertThrows(AgentOutputException.class, () -> parser.parseNarrative("{\"keyFindings\":[]}"));
		assertThrows(AgentOutputException.class, () -> parser.parseNarrative("{\"summary\":\"x\",\"keyFindings\":\"y\"}"));
		assertThrows(AgentOutputException.class, () -> parser.parseNarrative("{\"summary\":\"" + "x".repeat(1501) + "\"}"));
	}
}
