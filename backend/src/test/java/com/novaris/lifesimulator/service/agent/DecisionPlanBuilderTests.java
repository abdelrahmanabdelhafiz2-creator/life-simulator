package com.novaris.lifesimulator.service.agent;

import static com.novaris.lifesimulator.service.agent.AgentTestKit.TODAY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.PlanStep;
import com.novaris.lifesimulator.service.decision.DecisionModelAssembler;
import com.novaris.lifesimulator.service.decision.DecisionModelAssembler.Assembled;
import com.novaris.lifesimulator.service.decision.SheetData;
import com.novaris.lifesimulator.service.decision.SheetData.Header;
import com.novaris.lifesimulator.service.decision.SheetData.Item;
import com.novaris.lifesimulator.service.decision.SheetData.Value;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The analysis plan built from a decision input. Which analyses run follows from which facts exist: a step is included only
 * when what it needs is known, and a word in the objective ("future", "next five years") never adds one. The plan is then
 * validated like any other plan, so what it contains is something the engine can run.
 */
class DecisionPlanBuilderTests {

	private final DecisionPlanBuilder builder = new DecisionPlanBuilder();
	private final AgentTestKit kit = new AgentTestKit();

	private static Value known(String number) {
		return new Value(Value.KNOWN, new BigDecimal(number), null, null, "CONFIRMED", "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Value on(LocalDate date) {
		return new Value(Value.KNOWN, null, null, date, "CONFIRMED", "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Item item(String kind, String name, Map<String, Value> fields) {
		return new Item(UUID.randomUUID(), kind, name, fields);
	}

	private static Map<String, Value> scalars(Object... pairs) {
		Map<String, Value> map = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			map.put((String) pairs[i], (Value) pairs[i + 1]);
		}
		return map;
	}

	private Assembled assemble(Map<String, Value> scalars, Item... items) {
		return DecisionModelAssembler.assemble(new SheetData(new Header(UUID.randomUUID(), UUID.randomUUID(), null, null, null, 1), scalars, List.of(items)),
				DomainConfiguration.INDIVIDUAL, TODAY);
	}

	private static List<String> tools(AgentPlan plan) {
		return plan.steps().stream().map(PlanStep::tool).toList();
	}

	private void assertValid(AgentPlan plan) {
		assertEquals(plan.steps().size(), kit.validator.validate(plan, DomainConfiguration.INDIVIDUAL, TODAY).steps().size(), "the plan must pass the same validation as any other plan");
	}

	@Test
	void an_empty_decision_input_gets_only_the_summary_and_asks_what_would_help() {
		AgentPlan plan = builder.build(assemble(Map.of()), null);

		assertEquals(List.of("get_entity_summary"), tools(plan));
		assertTrue(plan.missingInformation().size() > 0 && plan.missingInformation().size() <= 5);
		assertTrue(plan.missingInformation().stream().allMatch(m -> m.severity().equals("QUALITY")), "a missing figure is a question, never a block");
		assertEquals("Analysis of the recorded decision inputs", plan.intent());
		assertValid(plan);
	}

	@Test
	void expenses_alone_add_nothing_to_project_or_to_stress() {
		AgentPlan plan = builder.build(assemble(scalars("MONTHLY_OUTFLOW", known("1800"))), "What happens over the next five years?");

		assertEquals(List.of("get_entity_summary"), tools(plan), "an unknown income cannot be projected or varied");
		assertEquals("What happens over the next five years?", plan.intent());
		assertValid(plan);
	}

	@Test
	void words_in_the_objective_never_change_the_steps() {
		var assembled = assemble(scalars("MONTHLY_INFLOW", known("3000"), "MONTHLY_OUTFLOW", known("1800")));

		List<String> plain = tools(builder.build(assembled, "overview"));
		for (String objective : List.of("a report on the next five years", "projection and long term future", "risk and sensitivity", "")) {
			assertEquals(plain, tools(builder.build(assembled, objective)), objective);
		}
		assertFalse(plain.contains("build_report"));
		assertFalse(plain.contains("project_trajectory"), "no date, no alternative and no horizon: nothing asks for a projection");
	}

	@Test
	void known_money_adds_a_risk_analysis_and_a_dated_goal_adds_a_projection_with_its_horizon_disclosed() {
		Item goal = item("OBJECTIVE", "Thesis", Map.of("HOURS_PER_WEEK", known("10"), "TARGET_DATE", on(LocalDate.of(2027, 6, 30))));
		AgentPlan plan = builder.build(assemble(scalars("WEEKLY_CAPACITY_HOURS", known("40"), "MONTHLY_INFLOW", known("3000"), "MONTHLY_OUTFLOW", known("1800")), goal), null);

		assertEquals(List.of("get_entity_summary", "prioritize_goals", "project_trajectory", "analyze_risk"), tools(plan));
		assertEquals(12, plan.steps().get(2).args().get("months").asInt());
		assertTrue(plan.assumptions().stream().anyMatch(a -> a.contains("No time horizon was given")), plan.assumptions().toString());
		assertEquals("GOAL_OPTIMIZATION_PRIORITIZATION", plan.capability());
		assertValid(plan);
	}

	@Test
	void a_horizon_the_user_gave_is_used_and_asks_for_a_projection_even_without_dates() {
		AgentPlan plan = builder.build(assemble(scalars("MONTHLY_INFLOW", known("3000"), "MONTHLY_OUTFLOW", known("1800"), "HORIZON_MONTHS", known("24"),
				"OPENING_BALANCE", known("5000"))), null);

		assertTrue(tools(plan).contains("project_trajectory"));
		var step = plan.steps().stream().filter(s -> s.tool().equals("project_trajectory")).findFirst().orElseThrow();
		assertEquals(24, step.args().get("months").asInt());
		assertEquals(0, new BigDecimal("5000").compareTo(step.args().get("openingBalance").decimalValue()));
		assertTrue(plan.assumptions().stream().noneMatch(a -> a.contains("No time horizon was given")));
		assertValid(plan);
	}

	@Test
	void alternatives_with_figures_are_simulated_compared_and_projected_and_the_cap_is_disclosed() {
		Item a = item("ALTERNATIVE", "Option A", Map.of("NEW_MONTHLY_INFLOW", known("4000")));
		Item b = item("ALTERNATIVE", "Option B", Map.of("NEW_MONTHLY_INFLOW", known("3500")));
		Item c = item("ALTERNATIVE", "Option C", Map.of("NEW_MONTHLY_OUTFLOW", known("1500")));
		Item none = item("ALTERNATIVE", "Option D", Map.of());
		AgentPlan plan = builder.build(assemble(scalars("MONTHLY_INFLOW", known("3000"), "MONTHLY_OUTFLOW", known("1800")), a, b, c, none), null);

		assertEquals("ADVANCED_DECISION_INTELLIGENCE", plan.capability());
		List<String> tools = tools(plan);
		assertEquals("get_entity_summary", tools.get(0));
		assertEquals("run_simulation", tools.get(1));
		assertEquals("compare_alternatives", tools.get(2));
		assertEquals(3, plan.steps().get(1).args().get("scenarios").size(), "Option D has no figures and is not simulated");
		assertEquals(3, tools.stream().filter(t -> t.equals("project_trajectory")).count(), "the baseline and two alternatives are projected");
		assertTrue(plan.assumptions().stream().anyMatch(s -> s.contains("Only the first 2 alternatives are projected")), plan.assumptions().toString());
		assertTrue(plan.assumptions().stream().anyMatch(s -> s.contains("No figures are recorded yet for: Option D")), plan.assumptions().toString());
		assertValid(plan);
	}

	@Test
	void the_arguments_come_from_recorded_values_and_nothing_is_added_to_them() {
		Item job = item("ALTERNATIVE", "New job", Map.of("NEW_MONTHLY_INFLOW", known("4000"), "START_MONTH", known("3")));
		AgentPlan plan = builder.build(assemble(scalars("MONTHLY_INFLOW", known("3000"), "MONTHLY_OUTFLOW", known("1800")), job), null);

		var change = plan.steps().get(1).args().get("scenarios").get(0).get("changes").get(0);
		assertEquals("SET_MONTHLY_INFLOW", change.get("type").asString());
		assertEquals(0, new BigDecimal("4000").compareTo(change.get("value").decimalValue()));
		assertEquals(3, change.get("effectiveMonth").asInt());
	}

	@Test
	void risks_without_money_or_time_known_still_get_a_risk_analysis_when_they_have_an_impact() {
		Item risk = item("RISK", "Rent increase", Map.of("MONTHLY_IMPACT", known("200"), "PROBABILITY", known("0.3")));
		AgentPlan plan = builder.build(assemble(Map.of(), risk), null);

		assertTrue(tools(plan).contains("analyze_risk"));
		assertValid(plan);
	}

	@Test
	void a_complete_sheet_gives_a_valid_plan_in_every_case_the_builder_can_produce() {
		Item goal = item("OBJECTIVE", "Thesis", Map.of("HOURS_PER_WEEK", known("10"), "COST", known("500")));
		Item job = item("ALTERNATIVE", "New job", Map.of("ADDED_WEEKLY_HOURS", known("20"), "ONE_TIME_COST", known("300")));
		Item risk = item("RISK", "Layoff", Map.of("MONTHLY_IMPACT", known("3000")));
		AgentPlan plan = builder.build(assemble(scalars("WEEKLY_CAPACITY_HOURS", known("40"), "MONTHLY_INFLOW", known("3000"), "MONTHLY_OUTFLOW", known("1800"),
				"RESERVE_TARGET", known("200"), "HORIZON_MONTHS", known("6")), goal, job, risk), "Should I take the job?");

		assertTrue(plan.steps().size() <= 8, "within the plan size limit: " + tools(plan));
		assertValid(plan);
		assertTrue(plan.assumptions().stream().anyMatch(s -> s.contains("not from a keyword in a sentence")));
	}
}
