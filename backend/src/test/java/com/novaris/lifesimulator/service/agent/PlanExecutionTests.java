package com.novaris.lifesimulator.service.agent;

import static com.novaris.lifesimulator.service.agent.AgentTestKit.TODAY;
import static com.novaris.lifesimulator.service.agent.AgentTestKit.d;
import static com.novaris.lifesimulator.service.agent.AgentTestKit.sampleModel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.service.agent.AgentPlanValidator.ValidatedPlan;
import com.novaris.lifesimulator.service.agent.AgentTool.PlanRejectedException;
import com.novaris.lifesimulator.service.agent.AgentTool.StepOutcome;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

import tools.jackson.databind.JsonNode;

/** Phase 6: the backend's validation of a plan, the controlled execution, and the explanation that needs no model. */
class PlanExecutionTests {

	private final AgentTestKit kit = new AgentTestKit();

	private AgentPlan plan(String stepsJson) {
		return kit.parser.parsePlan("{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"capability\":\"PERSONAL_DECISION_SIMULATION\",\"steps\":" + stepsJson + "}").plan();
	}

	private String rejection(String stepsJson) {
		return assertThrows(PlanRejectedException.class, () -> kit.validator.validate(plan(stepsJson), DomainConfiguration.INDIVIDUAL, TODAY)).getMessage();
	}

	private static String step(String tool, String args) {
		return "{\"tool\":\"" + tool + "\",\"args\":" + args + "}";
	}

	/* ---------- validation ---------- */

	@Test
	void a_well_formed_plan_over_registered_tools_is_accepted() {
		ValidatedPlan v = kit.validator.validate(plan("[" + step("get_entity_summary", "{}") + "," + step("run_simulation",
				"{\"scenarios\":[{\"name\":\"A\",\"changes\":[{\"type\":\"SCALE_OUTFLOW_PERCENT\",\"value\":-10}]}]}") + "," + step("build_report", "{}") + "]"),
				DomainConfiguration.INDIVIDUAL, TODAY);
		assertEquals(3, v.steps().size());
		assertEquals(CapabilityId.PERSONAL_DECISION_SIMULATION, v.capability());
	}

	@Test
	void every_kind_of_dangerous_or_malformed_step_is_refused_with_a_reason() {
		assertTrue(rejection("[" + step("run_sql", "{\"q\":\"select 1\"}") + "]").contains("not a registered tool"));
		assertTrue(rejection("[" + step("java.lang.Runtime.exec", "{}") + "]").contains("not a registered tool"));
		assertTrue(rejection("[" + step("get_entity_summary", "{\"userId\":\"someone-else\"}") + "]").contains("unknown argument \"userId\""));
		assertTrue(rejection("[" + step("run_simulation", "{\"scenarios\":[{\"name\":\"A\",\"changes\":[{\"type\":\"NUKE\"}]}]}") + "]").contains("unknown change type"));
		assertTrue(rejection("[" + step("run_simulation", "{\"scenarios\":[{\"name\":\"A\",\"changes\":[{\"type\":\"SET_CAPACITY\",\"value\":500}]}]}") + "]").contains("between 0 and 168"));
		assertTrue(rejection("[" + step("run_simulation", "{\"scenarios\":[{\"name\":\"A\",\"changes\":[{\"type\":\"REMOVE_OBJECTIVE\"}]}]}") + "]").contains("needs a \"target\""));
		assertTrue(rejection("[" + step("run_simulation", "{\"scenarios\":[{\"name\":\"A\",\"changes\":[]},{\"name\":\"a\",\"changes\":[]}]}") + "]").contains("used twice"));
		assertTrue(rejection("[" + step("project_trajectory", "{\"months\":61}") + "]").contains("between 1 and 60"));
		assertTrue(rejection("[" + step("analyze_risk", "{\"samples\":5001}") + "]").contains("between 1 and 5000"));
		assertTrue(rejection("[" + step("analyze_risk", "{\"ranges\":[{\"driver\":\"MONTHLY_INFLOW\",\"min\":5,\"mode\":3,\"max\":9}]}") + "]").contains("min <= mode <= max"));
		assertTrue(rejection("[" + step("compare_alternatives", "{\"alternatives\":[]}") + "]").contains("needs at least one"));
		assertTrue(rejection("[" + step("compare_alternatives", "{\"alternatives\":[{\"name\":\"A\"}],\"weights\":{\"TIME_BALANCE\":0}}") + "]").contains("must not all be zero"));
		assertTrue(rejection("[" + step("prioritize_goals", "{\"fundingLimit\":-1}") + "]").contains("between 0"));
		assertTrue(rejection("[" + step("get_decision_history", "{\"limit\":50}") + "]").contains("between 1 and 10"));
		assertTrue(rejection("[]").contains("no steps"));
	}

	@Test
	void all_problems_of_a_plan_are_reported_together() {
		String message = rejection("[" + step("run_sql", "{}") + "," + step("project_trajectory", "{\"months\":0}") + "," + step("build_report", "{}") + "," + step("get_entity_summary", "{}") + "]");
		assertTrue(message.contains("Step 1") && message.contains("Step 2") && message.contains("Step 3"), message);
	}

	@Test
	void a_capability_that_does_not_exist_or_has_no_tool_cannot_be_planned() {
		AgentPlan unknown = kit.parser.parsePlan("{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"capability\":\"MIND_READING\",\"steps\":[" + step("get_entity_summary", "{}") + "]}").plan();
		assertTrue(assertThrows(PlanRejectedException.class, () -> kit.validator.validate(unknown, DomainConfiguration.INDIVIDUAL, TODAY)).getMessage().contains("not a capability"));
		AgentPlan arch = kit.parser.parsePlan("{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"capability\":\"INDEPENDENT_PRODUCT_ARCHITECTURE\",\"steps\":[" + step("get_entity_summary", "{}") + "]}").plan();
		assertTrue(assertThrows(PlanRejectedException.class, () -> kit.validator.validate(arch, DomainConfiguration.INDIVIDUAL, TODAY)).getMessage().contains("no tool"));
	}

	@Test
	void a_required_gap_needs_a_question_and_becomes_the_clarification() {
		AgentPlan noQuestion = kit.parser.parsePlan("{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"capability\":\"PERSONAL_DECISION_SIMULATION\",\"steps\":[" + step("get_entity_summary", "{}")
				+ "],\"missingInformation\":[{\"field\":\"salary\",\"severity\":\"REQUIRED\"}]}").plan();
		assertThrows(PlanRejectedException.class, () -> kit.validator.validate(noQuestion, DomainConfiguration.INDIVIDUAL, TODAY));

		AgentPlan withQuestion = kit.parser.parsePlan("{\"schemaVersion\":\"1.0\",\"intent\":\"x\",\"capability\":\"PERSONAL_DECISION_SIMULATION\",\"steps\":[" + step("get_entity_summary", "{}")
				+ "],\"missingInformation\":[{\"field\":\"salary\",\"severity\":\"REQUIRED\",\"question\":\"What is the salary?\"},{\"field\":\"commute\",\"severity\":\"OPTIONAL\",\"question\":\"Commute?\"}]}").plan();
		ValidatedPlan v = kit.validator.validate(withQuestion, DomainConfiguration.INDIVIDUAL, TODAY);
		assertEquals("What is the salary?", v.clarification());
		assertEquals(2, v.missing().size());
	}

	@Test
	void the_default_plan_always_passes_validation_and_never_invents_scenarios() {
		DefaultPlanBuilder builder = new DefaultPlanBuilder();
		for (String objective : List.of("overview", "what happens over the next years", "give me a report", "")) {
			AgentPlan p = builder.build(objective, sampleModel());
			ValidatedPlan v = kit.validator.validate(p, DomainConfiguration.INDIVIDUAL, TODAY);
			assertEquals("get_entity_summary", p.steps().get(0).tool());
			assertFalse(p.steps().stream().anyMatch(s -> s.tool().equals("run_simulation") || s.tool().equals("compare_alternatives")));
			assertFalse(v.steps().isEmpty());
		}
		// A word in the objective is not a reason to project money that nobody gave: only an explicit request adds the report.
		assertFalse(builder.build("long term", sampleModel()).steps().stream().anyMatch(s -> s.tool().equals("project_trajectory")),
				"no trajectory is added because the objective mentions the future");
		assertFalse(builder.build("what happens next month", sampleModel()).steps().stream().anyMatch(s -> s.tool().equals("project_trajectory")));
		assertEquals("build_report", builder.build("a report please", sampleModel()).steps().getLast().tool());
	}

	/* ---------- execution ---------- */

	private AgentExecutionCoordinator.Execution run(String stepsJson) {
		ValidatedPlan v = kit.validator.validate(plan(stepsJson), DomainConfiguration.INDIVIDUAL, TODAY);
		return kit.executor.execute(v, sampleModel(), null, UUID.randomUUID(), TODAY, "objective");
	}

	@Test
	void validated_steps_run_in_order_over_the_model_and_return_exact_figures() {
		var exec = run("[" + step("get_entity_summary", "{}") + "," + step("run_simulation", "{\"scenarios\":[{\"name\":\"More\",\"changes\":[{\"type\":\"SET_CAPACITY\",\"value\":50}]}]}") + "]");
		assertTrue(exec.allCompleted());
		assertEquals(List.of("get_entity_summary", "run_simulation"), exec.steps().stream().map(StepOutcome::tool).toList());
		JsonNode baseline = exec.steps().get(0).data().path("result").path("baseline");
		assertEquals(d("-3.00"), baseline.path("timeBalance").decimalValue());
		assertEquals(d("7.00"), exec.steps().get(1).data().path("scenarios").get(0).path("metrics").path("timeBalance").decimalValue());
	}

	@Test
	void one_failing_step_does_not_stop_the_others() {
		AgentTool boom = new AgentTool() {
			public String name() { return "boom"; }
			public CapabilityId capability() { return CapabilityId.PERSONAL_DECISION_SIMULATION; }
			public String description() { return "fails"; }
			public String arguments() { return "none"; }
			public ValidatedStep validate(JsonNode args, ValidationContext c) { return new ValidatedStep("boom", Map.of()); }
			public StepOutcome execute(ValidatedStep s, ExecutionContext c) { throw new IllegalStateException("secret internals"); }
		};
		ToolRegistry registry = new ToolRegistry(List.of(boom, new SimulationTools.GetEntitySummaryTool()));
		AgentExecutionCoordinator executor = new AgentExecutionCoordinator(registry);
		ValidatedPlan v = new ValidatedPlan(plan("[]"), CapabilityId.PERSONAL_DECISION_SIMULATION,
				List.of(new AgentTool.ValidatedStep("boom", Map.of()), new AgentTool.ValidatedStep("get_entity_summary", Map.of())), List.of(), null);

		var exec = executor.execute(v, sampleModel(), null, UUID.randomUUID(), TODAY, "x");

		assertEquals(StepOutcome.Status.FAILED, exec.steps().get(0).status());
		assertFalse(exec.steps().get(0).message().contains("secret internals"), "internal error text must not reach the user");
		assertEquals(StepOutcome.Status.COMPLETED, exec.steps().get(1).status());
		assertFalse(exec.allCompleted());
	}

	@Test
	void a_step_that_names_an_unregistered_tool_cannot_be_executed_even_if_it_got_past_validation() {
		ValidatedPlan v = new ValidatedPlan(plan("[]"), CapabilityId.PERSONAL_DECISION_SIMULATION, List.of(new AgentTool.ValidatedStep("run_sql", Map.of())), List.of(), null);
		assertThrows(IllegalStateException.class, () -> kit.executor.execute(v, sampleModel(), null, UUID.randomUUID(), TODAY, "x"));
	}

	@Test
	void the_report_step_uses_only_the_results_of_the_steps_before_it() {
		var exec = run("[" + step("get_entity_summary", "{}") + "," + step("prioritize_goals", "{}") + "," + step("build_report", "{}") + "]");
		JsonNode report = exec.steps().get(2).data();
		List<String> sectionIds = new java.util.ArrayList<>();
		report.path("sections").forEach(s -> sectionIds.add(s.path("id").asString()));
		assertEquals(List.of("summary", "current-plan", "priorities"), sectionIds);
		assertTrue(report.path("insights").toString().contains("Time is short"));
	}

	@Test
	void a_report_without_any_result_is_skipped_not_invented() {
		ToolRegistry registry = new ToolRegistry(List.of(new HistoryAndReportTools.BuildReportTool()));
		var exec = new AgentExecutionCoordinator(registry).execute(new ValidatedPlan(plan("[]"), CapabilityId.DECISION_REPORTS_INSIGHTS,
				List.of(new AgentTool.ValidatedStep("build_report", Map.of())), List.of(), null), sampleModel(), null, UUID.randomUUID(), TODAY, "x");
		assertEquals(StepOutcome.Status.SKIPPED, exec.steps().get(0).status());
	}

	/* ---------- explanation without a model ---------- */

	@Test
	void the_deterministic_explanation_only_contains_numbers_that_are_in_the_results() {
		var exec = run("[" + step("get_entity_summary", "{}") + "," + step("run_simulation", "{\"scenarios\":[{\"name\":\"More\",\"changes\":[{\"type\":\"SET_CAPACITY\",\"value\":50}]}]}") + ","
				+ step("compare_alternatives", "{\"alternatives\":[{\"name\":\"Cut\",\"changes\":[{\"type\":\"SCALE_OUTFLOW_PERCENT\",\"value\":-10}]}]}") + ","
				+ step("project_trajectory", "{\"months\":12,\"openingBalance\":1000}") + "," + step("analyze_risk", "{\"ranges\":[{\"driver\":\"MONTHLY_INFLOW\",\"min\":2000,\"mode\":3000,\"max\":3400}],\"samples\":300,\"seed\":5}") + ","
				+ step("prioritize_goals", "{}") + "]");
		AnalysisNarrative n = DeterministicNarrator.narrate(exec.steps(), List.of(new MissingInfo("commute", "QUALITY", "How long is the commute?")), List.of("An assumption."), List.of());

		assertTrue(n.summary().startsWith("Based on your saved figures"));
		assertFalse(n.keyFindings().isEmpty());
		assertEquals(List.of("How long is the commute?"), n.followUpQuestions());
		tools.jackson.databind.node.ObjectNode all = AgentJson.MAPPER.createObjectNode();
		exec.steps().forEach(s -> all.set(s.tool(), s.data()));
		assertEquals(List.of(), NarrativeGrounding.ungrounded(n, all), "every number in the standard explanation must come from the results");
		assertTrue(n.keyFindings().stream().anyMatch(f -> f.contains("-3.00")), n.keyFindings().toString());
	}

	@Test
	void steps_that_did_not_run_are_reported_as_limitations() {
		AnalysisNarrative n = DeterministicNarrator.narrate(List.of(StepOutcome.failed("project_trajectory", CapabilityId.LONG_TERM_TRAJECTORY_SIMULATION, "boom")),
				List.of(new MissingInfo("salary", "REQUIRED", "What salary?")), List.of(), List.of("A warning."));
		assertEquals("No analysis step produced a result.", n.summary());
		assertTrue(n.limitations().stream().anyMatch(l -> l.contains("project_trajectory") && l.contains("boom")));
		assertTrue(n.limitations().contains("A warning."));
		assertTrue(n.limitations().stream().anyMatch(l -> l.contains("missing information: salary")));
	}
}
