package com.novaris.lifesimulator.service.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.novaris.lifesimulator.service.agent.OperationParser.Fact;
import com.novaris.lifesimulator.service.agent.OperationParser.Parsed;
import com.novaris.lifesimulator.service.agent.OperationParser.Rejected;
import com.novaris.lifesimulator.service.agent.OperationParser.Type;

import tools.jackson.databind.JsonNode;

/** Validation of what the model proposes to save, and the rule that saved numbers must come from the user's own words. */
class OperationRulesTests {

	private static JsonNode fields(String json) {
		return AgentJson.parseObject(json);
	}

	private static Parsed parse(Type type, String json) {
		return OperationParser.parse(type, fields(json));
	}

	private static String reason(Type type, String json) {
		return assertThrows(Rejected.class, () -> parse(type, json)).getMessage();
	}

	/* ---------- field validation ---------- */

	@Test
	void a_complete_goal_is_parsed_into_a_canonical_payload_and_facts() {
		Parsed p = parse(Type.CREATE_GOAL, "{\"title\":\"Learn guitar\",\"targetDate\":\"2027-06-30\",\"requiredWeeklyHours\":5,\"estimatedBudget\":120.50,\"priority\":\"high\",\"note\":\"ignored\"}");
		assertEquals("Learn guitar", p.payload().get("title"));
		assertEquals("HIGH", p.payload().get("priority"));
		assertFalse(p.payload().containsKey("note"), "unknown fields are never stored");
		assertEquals(Set.of("requiredWeeklyHours", "estimatedBudget"), p.facts().stream().map(Fact::field).collect(java.util.stream.Collectors.toSet()));
		assertTrue(p.summary().contains("Learn guitar") && p.summary().contains("2027-06-30"));
	}

	@Test
	void the_stored_payload_parses_again_to_the_same_operation() {
		Parsed first = parse(Type.CREATE_EVENT, "{\"title\":\"Gym\",\"dayOfWeek\":2,\"startTime\":\"18:30\",\"durationMinutes\":90,\"recurrence\":\"weekly\"}");
		Parsed second = OperationParser.parse(Type.CREATE_EVENT, AgentJson.tree(first.payload()));
		assertEquals(first.payload(), second.payload());
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"CREATE_GOAL|{\"targetDate\":\"2027-01-01\"}|title",
			"CREATE_GOAL|{\"title\":\"x\"}|target date",
			"CREATE_GOAL|{\"title\":\"x\",\"targetDate\":\"next summer\"}|date like",
			"CREATE_GOAL|{\"title\":\"x\",\"targetDate\":\"2027-01-01\",\"requiredWeeklyHours\":169}|between",
			"CREATE_GOAL|{\"title\":\"x\",\"targetDate\":\"2027-01-01\",\"estimatedBudget\":-1}|between",
			"CREATE_GOAL|{\"title\":\"x\",\"targetDate\":\"2027-01-01\",\"priority\":\"URGENT\"}|one of",
			"CREATE_GOAL|{\"title\":\"x\",\"targetDate\":\"2027-01-01\",\"progressPercent\":101}|between",
			"CREATE_EVENT|{\"title\":\"x\",\"dayOfWeek\":7,\"startTime\":\"09:00\",\"durationMinutes\":60}|between",
			"CREATE_EVENT|{\"title\":\"x\",\"dayOfWeek\":1,\"startTime\":\"9am\",\"durationMinutes\":60}|14:30",
			"CREATE_EVENT|{\"title\":\"x\",\"dayOfWeek\":1,\"startTime\":\"09:00\",\"durationMinutes\":5}|between",
			"CREATE_EVENT|{\"title\":\"x\",\"dayOfWeek\":1.5,\"startTime\":\"09:00\",\"durationMinutes\":60}|whole number",
			"CREATE_INCOME|{\"title\":\"x\",\"amount\":0,\"frequency\":\"MONTHLY\"}|between",
			"CREATE_INCOME|{\"title\":\"x\",\"amount\":10}|frequency",
			"CREATE_EXPENSE|{\"title\":\"x\",\"amount\":10,\"frequency\":\"YEARLY\"}|one of",
			"SET_PREFERENCES|{}|capacity",
			"SET_PREFERENCES|{\"weeklyCapacityHours\":200}|between",
			"UPDATE_GOAL|{\"title\":\"x\"}|id",
			"UPDATE_GOAL|{\"id\":\"not-a-uuid\",\"title\":\"x\"}|valid id",
			"UPDATE_GOAL|{\"id\":\"3f2b8c1e-7f56-4b1b-9a62-0d5a1f8f9c11\"}|nothing to change",
			"CREATE_ENTITY|{\"name\":\"Acme\"}|entityType",
			"CREATE_ENTITY|{\"name\":\"Acme\",\"entityType\":\"HOLDING\"}|one of",
			"CREATE_ENTITY_ITEM|{\"name\":\"x\"}|kind",
			"CREATE_ENTITY_ITEM|{\"kind\":\"INFLOW\"}|name",
			"CREATE_ENTITY_ITEM|{\"kind\":\"RISK\",\"name\":\"x\",\"probability\":1.5}|between",
			"UPDATE_ENTITY_ITEM|{\"kind\":\"INFLOW\",\"name\":\"Revenue\"}|nothing to change"})
	void invalid_operations_are_refused_with_a_reason_a_person_can_read(String type, String json, String expected) {
		String message = reason(Type.valueOf(type), json);
		assertTrue(message.toLowerCase().contains(expected.toLowerCase()), message);
	}

	@Test
	void an_unknown_operation_name_is_refused() {
		assertThrows(Rejected.class, () -> OperationParser.typeOf("DROP_TABLE"));
		assertThrows(Rejected.class, () -> OperationParser.typeOf(null));
		assertEquals(Type.CREATE_GOAL, OperationParser.typeOf(" create_goal "));
	}

	@Test
	void only_creates_can_run_without_confirmation() {
		for (Type t : Type.values()) {
			boolean changes = t == Type.UPDATE_GOAL || t == Type.SET_PREFERENCES || t == Type.UPDATE_ENTITY_ITEM || t == Type.DELETE_ENTITY_ITEM;
			assertEquals(changes, t.changesExisting(), t.name());
		}
	}

	@Test
	void each_operation_belongs_to_exactly_one_kind_of_subject_except_creating_an_entity() {
		for (Type t : Type.values()) {
			if (t == Type.CREATE_ENTITY) {
				assertFalse(t.forIndividual() || t.forEntity());
			}
			else {
				assertTrue(t.forIndividual() ^ t.forEntity(), t.name());
			}
		}
	}

	/* ---------- numbers must come from the user ---------- */

	private static Set<BigDecimal> said(String text) {
		return NumberText.numbers(text, true);
	}

	@Test
	void numbers_are_found_in_digits_separators_suffixes_and_words() {
		assertTrue(NumberText.contains(said("I earn $2,500.50 a month"), new BigDecimal("2500.5")));
		assertTrue(NumberText.contains(said("around 2k"), new BigDecimal("2000")));
		assertTrue(NumberText.contains(said("1.5 million"), new BigDecimal("1500000")));
		assertTrue(NumberText.contains(said("three hours"), new BigDecimal("3")));
		assertTrue(NumberText.contains(said("twenty percent"), new BigDecimal("20")));
		assertTrue(NumberText.contains(said("half an hour"), new BigDecimal("0.5")));
		assertFalse(NumberText.contains(said("I earn 2500"), new BigDecimal("173.33")));
		assertFalse(NumberText.contains(said("order 12345"), new BigDecimal("1234")), "a longer number is not a shorter one");
		assertTrue(said(null).isEmpty());
	}

	@Test
	void a_value_counts_as_stated_only_in_its_own_unit() {
		Set<BigDecimal> text = said("two hours on Monday, 40 a week for groceries, and a 15% chance, 90 minutes");
		assertTrue(OperationService.grounded(new Fact("amount", new BigDecimal("40"), Fact.Unit.MONEY), text));
		assertFalse(OperationService.grounded(new Fact("amount", new BigDecimal("173.33"), Fact.Unit.MONEY), text), "a weekly figure converted to monthly was never said");
		assertTrue(OperationService.grounded(new Fact("durationMinutes", new BigDecimal("120"), Fact.Unit.MINUTES), text), "two hours is 120 minutes");
		assertTrue(OperationService.grounded(new Fact("durationMinutes", new BigDecimal("90"), Fact.Unit.MINUTES), text));
		assertFalse(OperationService.grounded(new Fact("durationMinutes", new BigDecimal("45"), Fact.Unit.MINUTES), text));
		assertTrue(OperationService.grounded(new Fact("probability", new BigDecimal("0.15"), Fact.Unit.PROBABILITY), text), "15 percent is 0.15");
		assertFalse(OperationService.grounded(new Fact("probability", new BigDecimal("0.30"), Fact.Unit.PROBABILITY), text));
		assertTrue(OperationService.grounded(new Fact("requiredWeeklyHours", new BigDecimal("2.00"), Fact.Unit.HOURS), text), "scale does not matter");
	}

	/* ---------- grounding of an explanation ---------- */

	@Test
	void an_explanation_may_only_use_numbers_from_the_verified_results() {
		JsonNode results = AgentJson.parseObject("{\"baseline\":{\"timeBalance\":-5.00,\"monthlyBalance\":1200.00,\"required\":45.00},\"when\":\"2027-02-14\",\"name\":\"Plan 7\"}");
		var ok = new com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative("The balance is -5.00 h and the money balance is $1,200.00 on 2027-02-14 for Plan 7.",
				List.of("45 hours are required in 3 steps, 100 percent of it."), List.of(), List.of(), List.of(), List.of());
		assertEquals(List.of(), NarrativeGrounding.ungrounded(ok, results));

		var bad = new com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative("You will save 7300 and gain 31.5 hours.", List.of("1,900.25 is spare"),
				List.of(), List.of(), List.of(), List.of());
		assertEquals(List.of("7300", "31.5", "1900.25"), NarrativeGrounding.ungrounded(bad, results));
	}
}
