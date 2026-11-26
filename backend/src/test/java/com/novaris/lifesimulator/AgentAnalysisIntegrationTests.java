package com.novaris.lifesimulator;

import static com.novaris.lifesimulator.testsupport.ScriptedModel.extraction;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.narrative;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.planOf;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.setItem;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.setSheet;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.step;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;

/**
 * Phase 6 and the end-to-end journeys of Phase 11 (individual, company, platform, incomplete information, provider
 * failure, isolation). The model is a <b>simulated</b> scripted double; the planning, validation, deterministic engine,
 * grounding checks, persistence and reports are the real code.
 */
class AgentAnalysisIntegrationTests extends AgentIntegrationTestBase {

	private static final String SIMULATION = planOf("PERSONAL_DECISION_SIMULATION",
			step("get_entity_summary", "{}"),
			step("run_simulation", "{\"scenarios\":[{\"name\":\"More capacity\",\"changes\":[{\"type\":\"SET_CAPACITY\",\"value\":50}]}]}"));

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	/** Goals need 30 + 15 = 45 h against 40 h capacity (-5 h); income 3000 and expenses 1800 a month. */
	private void seedIndividual(Account a) throws Exception {
		createGoal(a, "Thesis", "2027-06-30", "30", "0");
		createGoal(a, "Side project", "2027-09-30", "15", "0");
		postOk(a, "/api/v1/income", "{\"title\":\"Job\",\"amount\":3000,\"frequency\":\"MONTHLY\",\"category\":\"Work\"}");
		postOk(a, "/api/v1/expenses", "{\"title\":\"Living\",\"amount\":1800,\"frequency\":\"MONTHLY\",\"category\":\"Home\"}");
	}

	private JsonNode analyze(Account a, String objective, String extra) throws Exception {
		return postOk(a, "/api/v1/agent/analyze", "{\"objective\":" + json.writeValueAsString(objective) + (extra.isEmpty() ? "" : "," + extra) + "}");
	}

	/** AVAILABLE, PARTIAL or UNAVAILABLE for one metric of the analysis coverage. */
	private static String metricStatus(JsonNode analysis, String key) {
		for (JsonNode m : analysis.get("coverage").get("metrics")) {
			if (key.equals(m.get("key").asString())) return m.get("status").asString();
		}
		throw new AssertionError("no metric " + key + " in " + analysis.get("coverage"));
	}

	private static boolean isNull(JsonNode n) {
		return n == null || n.isNull() || n.isMissingNode();
	}

	private static JsonNode stepOf(JsonNode analysis, String tool) {
		for (JsonNode s : analysis.get("steps")) {
			if (s.get("tool").asString().equals(tool)) return s;
		}
		throw new AssertionError("no step " + tool + " in " + analysis.get("steps"));
	}

	/* ====================== Scenario A: individual ====================== */

	@Test
	void an_individual_journey_ends_in_a_verified_analysis_explained_from_its_own_numbers() throws Exception {
		Account a = newAccount("indiv");
		seedIndividual(a);
		MODEL.plan(SIMULATION);
		MODEL.explain(narrative("The weekly time balance is -5.00 h, and it becomes 5.00 h with more capacity.",
				"The plan needs 45.00 h per week against 40.00 h available."));

		JsonNode r = analyze(a, "Can I finish both goals if I take on more hours?", "");

		assertEquals("COMPLETED", r.get("status").asString());
		assertEquals("AI", r.get("planSource").asString());
		assertEquals("AI", r.get("narrative").get("source").asString());
		assertTrue(r.get("provider").get("providerUsed").asBoolean());
		assertEquals("INDIVIDUAL", r.get("entityKind").asString());
		assertEquals(2, r.get("steps").size());
		JsonNode baseline = stepOf(r, "get_entity_summary").get("data").get("result").get("baseline");
		assertEquals(d("-5.00"), baseline.get("timeBalance").decimalValue());
		assertEquals(d("45.00"), baseline.get("required").decimalValue());
		assertEquals(d("1200.00"), baseline.get("monthlyBalance").decimalValue());
		JsonNode scenario = stepOf(r, "run_simulation").get("data").get("scenarios").get(0);
		assertEquals(d("5.00"), scenario.get("metrics").get("timeBalance").decimalValue());
		assertEquals(d("10.00"), scenario.get("deltas").get("timeBalance").decimalValue());
		assertEquals("TIME_DEFICIT", scenario.get("resolvedConflicts").get(0).get("type").asString());
		assertNotNull(r.get("analysisId").asString());
		assertEquals("1.2.0", r.get("engineVersion").asString());
		assertEquals("3.0.0", r.get("promptVersion").asString());
		assertEquals("1.1.0", r.get("contractVersion").asString());
		for (String core : List.of("WEEKLY_TIME_AVAILABLE", "WEEKLY_TIME_REQUIRED", "WEEKLY_TIME_BALANCE", "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE")) {
			assertEquals("AVAILABLE", metricStatus(r, core), core + ": everything the plan needs was supplied");
		}

		// The stored analysis is returned exactly as it was produced.
		JsonNode again = getOk(a, "/api/v1/agent/analyses/" + r.get("analysisId").asString());
		assertEquals(r.get("steps"), again.get("steps"));
		assertEquals(r.get("narrative"), again.get("narrative"));
	}

	@Test
	void the_engine_agrees_with_the_existing_what_if_endpoint_on_the_same_data() throws Exception {
		Account a = newAccount("parity");
		seedIndividual(a);
		MODEL.plan(planOf("PERSONAL_DECISION_SIMULATION", step("get_entity_summary", "{}")));
		JsonNode agent = stepOf(analyze(a, "overview", ""), "get_entity_summary").get("data").get("result");
		JsonNode legacy = postOk(a, "/api/v1/scenarios/evaluate", "{}").get("baseline");

		JsonNode b = agent.get("baseline");
		assertEquals(legacy.get("availableWeeklyHours").decimalValue(), b.get("available").decimalValue());
		assertEquals(legacy.get("requiredGoalHours").decimalValue(), b.get("required").decimalValue());
		assertEquals(legacy.get("weeklyTimeBalance").decimalValue(), b.get("timeBalance").decimalValue());
		assertEquals(legacy.get("monthlyBalance").decimalValue(), b.get("monthlyBalance").decimalValue());
		assertEquals(legacy.get("conflictCount").asInt(), b.get("conflictCount").asInt());
	}

	@Test
	void an_explanation_with_a_number_that_is_not_in_the_results_is_discarded_and_replaced() throws Exception {
		Account a = newAccount("fabricated");
		seedIndividual(a);
		MODEL.plan(SIMULATION);
		MODEL.explain(narrative("You will have 77.00 spare hours every week.", "The balance is -5.00 h."));

		JsonNode r = analyze(a, "Will I have spare time?", "");

		assertEquals("DETERMINISTIC", r.get("narrative").get("source").asString());
		assertTrue(r.get("narrative").get("note").asString().contains("77"), r.get("narrative").get("note").asString());
		assertTrue(r.get("narrative").get("note").asString().contains("discarded"));
		assertFalse(r.get("narrative").get("content").get("summary").asString().contains("77"));
		assertTrue(r.get("provider").get("providerUsed").asBoolean(), "the model did run; only its text was rejected");
	}

	/* ====================== An analysis the user builds themselves (Decision Lab builder) ====================== */

	private static final String CUT_COSTS = step("compare_alternatives",
			"{\"alternatives\":[{\"name\":\"Cut costs\",\"changes\":[{\"type\":\"SET_MONTHLY_OUTFLOW\",\"value\":100}]}],\"weights\":{\"RESERVE_GAP\":1,\"MONTHLY_OUTFLOW\":1}}");

	@Test
	void an_analysis_the_user_builds_runs_with_no_model_and_is_filed_as_direct() throws Exception {
		Account a = newAccount("direct");
		seedIndividual(a);

		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"objective\":\"Is cutting costs better?\",\"useAi\":false,\"steps\":[" + CUT_COSTS + "]}");

		assertEquals("DIRECT", r.get("planSource").asString());
		assertEquals("ADVANCED_DECISION_INTELLIGENCE", r.get("capability").asString());
		assertFalse(r.get("provider").get("providerUsed").asBoolean());
		assertEquals(0, LLM.chatRequests().size(), "no model was asked to plan or to explain");
		assertEquals("COMPLETED", r.get("status").asString());
		JsonNode data = stepOf(r, "compare_alternatives").get("data");
		assertEquals("Cut costs", data.get("highestScoring").asString());
		assertEquals(2, data.get("weights").size(), "only the two chosen criteria count");
		assertTrue(data.get("weights").has("RESERVE_GAP") && data.get("weights").has("MONTHLY_OUTFLOW"));
		assertEquals(2, data.get("ranking").get(0).get("criteria").size());
		assertEquals("DETERMINISTIC", r.get("narrative").get("source").asString());

		JsonNode stored = getOk(a, "/api/v1/agent/analyses/" + r.get("analysisId").asString());
		assertEquals("DIRECT", stored.get("planSource").asString());
		assertEquals(r.get("steps"), stored.get("steps"));
	}

	@Test
	void a_user_built_analysis_can_still_be_worded_by_the_model_whose_numbers_are_verified() throws Exception {
		Account a = newAccount("directai");
		seedIndividual(a);
		MODEL.explain(narrative("The cheaper option wins on both criteria."));

		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"objective\":\"Is cutting costs better?\",\"steps\":[" + CUT_COSTS + "]}");

		assertEquals("DIRECT", r.get("planSource").asString());
		assertEquals("AI", r.get("narrative").get("source").asString());
		assertTrue(r.get("provider").get("providerUsed").asBoolean());
		assertEquals(1, LLM.chatRequests().size(), "only the explanation was requested: the plan is the user's own");
		assertEquals(0, MODEL.count(com.novaris.lifesimulator.testsupport.ScriptedModel.Task.PLAN));
		assertEquals(1, MODEL.count(com.novaris.lifesimulator.testsupport.ScriptedModel.Task.EXPLAIN));
	}

	@Test
	void a_user_built_analysis_is_validated_like_any_plan_and_nothing_runs_when_it_is_refused() throws Exception {
		Account a = newAccount("directbad");
		seedIndividual(a);
		for (String bad : List.of(
				step("run_sql", "{\"query\":\"select * from users\"}"),
				step("compare_alternatives", "{\"alternatives\":[{\"name\":\"x\"}],\"weights\":{\"NOT_A_CRITERION\":1}}"),
				step("compare_alternatives", "{\"alternatives\":[{\"name\":\"x\",\"changes\":[{\"type\":\"EXECUTE_SHELL\",\"value\":1}]}]}"),
				step("run_simulation", "{\"scenarios\":[{\"name\":\"x\",\"changes\":[{\"type\":\"SET_CAPACITY\",\"value\":99999999}]}]}"))) {
			MvcResult r = postRaw(a, "/api/v1/agent/analyze", "{\"objective\":\"x\",\"useAi\":false,\"steps\":[" + bad + "]}");
			assertEquals(400, r.getResponse().getStatus(), bad);
			assertEquals("INVALID_ANALYSIS_PLAN", read(r).get("code").asString(), bad);
		}
		assertEquals(400, postRaw(a, "/api/v1/agent/analyze", "{\"objective\":\"x\",\"steps\":["
				+ String.join(",", java.util.Collections.nCopies(13, step("get_entity_summary", "{}"))) + "]}").getResponse().getStatus(), "more than 12 steps");
		assertEquals(0, getOk(a, "/api/v1/agent/analyses").size(), "a refused plan stores nothing");
		assertEquals(0, LLM.chatRequests().size());
	}

	@Test
	void the_comparison_accepts_every_catalog_criterion_and_the_contract_lists_them() throws Exception {
		Account a = newAccount("catalog");
		seedIndividual(a);
		String all = "{\"TIME_BALANCE\":1,\"MONTHLY_BALANCE\":1,\"CONFLICT_COUNT\":1,\"RESERVE_GAP\":1,\"AVAILABLE_HOURS\":1,\"REQUIRED_HOURS\":1,\"MONTHLY_INFLOW\":1,\"MONTHLY_OUTFLOW\":1}";
		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"objective\":\"all criteria\",\"useAi\":false,\"steps\":[" + step("compare_alternatives",
				"{\"alternatives\":[{\"name\":\"More income\",\"changes\":[{\"type\":\"ADD_MONTHLY_INFLOW\",\"value\":300}]}],\"weights\":" + all + "}") + "]}");
		JsonNode weights = stepOf(r, "compare_alternatives").get("data").get("weights");
		assertEquals(8, weights.size());
		java.math.BigDecimal sum = java.math.BigDecimal.ZERO;
		for (JsonNode w : weights) sum = sum.add(w.decimalValue());
		assertEquals(0, sum.compareTo(java.math.BigDecimal.ONE), "weights always sum to exactly 1: " + sum);

		JsonNode contract = getOk(a, "/api/v1/agent/capabilities");
		for (JsonNode c : contract.get("capabilities")) {
			assertEquals("IMPLEMENTED", c.get("status").asString(), c.get("id").asString());
			if (c.get("id").asString().equals("ADVANCED_DECISION_INTELLIGENCE")) {
				assertTrue(c.get("inputStructure").asString().contains("RESERVE_GAP"));
			}
		}
	}

	@Test
	void a_plan_with_an_unregistered_tool_or_invalid_arguments_is_rejected_before_anything_runs() throws Exception {
		Account a = newAccount("badplan");
		seedIndividual(a);
		MODEL.explain(narrative("Standard overview."));

		for (String bad : List.of(
				planOf("PERSONAL_DECISION_SIMULATION", step("run_sql", "{\"query\":\"select * from users\"}")),
				planOf("PERSONAL_DECISION_SIMULATION", step("get_entity_summary", "{\"entityId\":\"00000000-0000-0000-0000-000000000000\"}")),
				planOf("PERSONAL_DECISION_SIMULATION", step("run_simulation", "{\"scenarios\":[{\"name\":\"x\",\"changes\":[{\"type\":\"SET_CAPACITY\",\"value\":99999999}]}]}")),
				planOf("PERSONAL_DECISION_SIMULATION", step("run_simulation", "{\"scenarios\":[{\"name\":\"x\",\"changes\":[{\"type\":\"EXECUTE_SHELL\",\"value\":1}]}]}")),
				planOf("INDEPENDENT_PRODUCT_ARCHITECTURE", step("get_entity_summary", "{}")),
				planOf("TELEPATHY", step("get_entity_summary", "{}")),
				planOf("PERSONAL_DECISION_SIMULATION", step("build_report", "{}"), step("get_entity_summary", "{}")),
				"{\"schemaVersion\":\"2.0\",\"intent\":\"x\",\"capability\":\"PERSONAL_DECISION_SIMULATION\",\"steps\":[]}")) {
			MODEL.plan(bad);
			JsonNode r = analyze(a, "overview", "");
			assertEquals("DETERMINISTIC_DEFAULT", r.get("planSource").asString(), bad);
			assertTrue(r.get("warnings").toString().contains("rejected") || r.get("warnings").toString().contains("could not be read"), bad + " -> " + r.get("warnings"));
			assertEquals("get_entity_summary", r.get("steps").get(0).get("tool").asString());
			for (JsonNode s : r.get("steps")) {
				assertTrue(Set.of("get_entity_summary", "prioritize_goals", "analyze_risk").contains(s.get("tool").asString()), "only the default plan may run: " + s.get("tool"));
			}
		}
	}

	@Test
	void a_provider_outage_still_returns_the_verified_numbers_and_does_not_claim_ai_was_used() throws Exception {
		Account a = newAccount("outage");
		seedIndividual(a);
		MODEL.planWith(b -> Reply.error(503, "high demand"));
		MODEL.explainWith(b -> Reply.error(503, "high demand"));

		JsonNode r = analyze(a, "What does my plan look like?", "");

		assertEquals("DETERMINISTIC_DEFAULT", r.get("planSource").asString());
		assertFalse(r.get("provider").get("providerUsed").asBoolean());
		assertEquals("DETERMINISTIC", r.get("narrative").get("source").asString());
		assertTrue(r.get("provider").get("statusMessage").asString().contains("could not be used"), r.get("provider").get("statusMessage").asString());
		assertTrue(r.get("warnings").toString().contains("no AI took part"));
		assertEquals(d("-5.00"), stepOf(r, "get_entity_summary").get("data").get("result").get("baseline").get("timeBalance").decimalValue());
		assertTrue(r.get("narrative").get("content").get("summary").asString().startsWith("Based on your saved figures"));
	}

	@Test
	void asking_for_no_ai_makes_no_model_request_at_all() throws Exception {
		Account a = newAccount("noai");
		seedIndividual(a);
		JsonNode r = analyze(a, "overview", "\"useAi\":false");
		assertEquals("DETERMINISTIC_DEFAULT", r.get("planSource").asString());
		assertEquals("DETERMINISTIC", r.get("narrative").get("source").asString());
		assertFalse(r.get("provider").get("providerUsed").asBoolean());
		assertEquals(0, LLM.chatRequests().size());
	}

	/* ====================== Scenario D: incomplete information ====================== */

	@Test
	void one_goal_is_enough_to_analyze_and_the_gaps_are_disclosed_not_blocking() throws Exception {
		Account a = newAccount("onegoal");
		createGoal(a, "Learn guitar", "2027-06-30", "5", "0");
		MODEL.plan(planOf("GOAL_OPTIMIZATION_PRIORITIZATION", step("get_entity_summary", "{}"), step("prioritize_goals", "{}"),
				step("project_trajectory", "{\"months\":6}"), step("analyze_risk", "{}")));
		MODEL.explain(narrative("With one goal there is room in the week."));

		JsonNode r = analyze(a, "What should I focus on?", "");

		// A goal alone supports the time figures. The money figures need income and expenses, so the analysis says PARTIAL
		// and shows no money figure instead of a made-up one.
		assertEquals("PARTIAL", r.get("status").asString());
		assertEquals(4, r.get("steps").size());
		for (JsonNode s : r.get("steps")) {
			assertNotEquals("FAILED", s.get("status").asString(), s.toString());
		}
		assertEquals("AVAILABLE", metricStatus(r, "WEEKLY_TIME_BALANCE"));
		assertEquals("UNAVAILABLE", metricStatus(r, "MONTHLY_BALANCE"));
		JsonNode baseline = stepOf(r, "get_entity_summary").get("data").get("result").get("baseline");
		assertEquals(d("35.00"), baseline.get("timeBalance").decimalValue(), "40 h of capacity minus the 5 h of the goal");
		assertTrue(isNull(baseline.get("monthlyBalance")), "no income and no expenses are saved, so there is no balance: not 0");
		JsonNode trajectory = stepOf(r, "project_trajectory");
		if ("COMPLETED".equals(trajectory.get("status").asString())) {
			for (JsonNode period : trajectory.get("data").get("periods")) {
				assertTrue(isNull(period.get("monthlyBalance")) && isNull(period.get("cashBalance")) && isNull(period.get("fundedBalance")),
						"a projection of unknown money must not invent a balance: " + period);
			}
		}
		assertTrue(r.get("coverage").get("unknownInputs").toString().contains("Monthly"), r.get("coverage").toString());
		assertTrue(isNull(r.get("clarification")));
	}

	@Test
	void a_required_input_that_is_missing_asks_one_question_and_the_rest_still_runs() throws Exception {
		Account a = newAccount("clarify");
		seedIndividual(a);
		MODEL.plan("{\"schemaVersion\":\"1.0\",\"intent\":\"compare two offers\",\"capability\":\"ADVANCED_DECISION_INTELLIGENCE\","
				+ "\"steps\":[{\"tool\":\"get_entity_summary\",\"args\":{}}],\"assumptions\":[],"
				+ "\"missingInformation\":[{\"field\":\"offerB.salary\",\"severity\":\"REQUIRED\",\"question\":\"What salary does offer B pay?\"},"
				+ "{\"field\":\"commute\",\"severity\":\"QUALITY\",\"question\":\"How long is the commute?\"}],\"clarification\":null,\"expectedOutputs\":[]}");
		MODEL.explain(narrative("Offer B cannot be compared yet."));

		JsonNode r = analyze(a, "Compare offer A and offer B", "");

		assertEquals("NEEDS_CLARIFICATION", r.get("status").asString());
		assertEquals("What salary does offer B pay?", r.get("clarification").asString());
		assertEquals("COMPLETED", stepOf(r, "get_entity_summary").get("status").asString());
		assertEquals(2, r.get("missingInformation").size());
		assertEquals("REQUIRED", r.get("missingInformation").get(0).get("severity").asString());
	}

	@Test
	void an_empty_account_can_still_be_analyzed_and_is_told_nothing_is_saved() throws Exception {
		Account a = newAccount("empty");
		JsonNode r = analyze(a, "overview", "\"useAi\":false");
		// Nothing is saved: there is no spare time to report (nothing needs any), no balance, no trajectory. Not zeros, not surpluses.
		JsonNode baseline = stepOf(r, "get_entity_summary").get("data").get("result").get("baseline");
		assertTrue(isNull(baseline.get("timeBalance")), "no goal is saved, so a time balance would be invented: " + baseline);
		assertTrue(isNull(baseline.get("monthlyBalance")), baseline.toString());
		assertEquals("PARTIAL", r.get("status").asString());
		assertEquals("UNAVAILABLE", metricStatus(r, "MONTHLY_BALANCE"));
		assertEquals("UNAVAILABLE", metricStatus(r, "WEEKLY_TIME_BALANCE"));
		assertTrue(r.get("missingInformation").get(0).get("question").asString().contains("Nothing is saved yet"), r.get("missingInformation").toString());
	}

	/* ====================== Scenarios B and C: company and platform ====================== */

	private String entityWithData(Account a, String type, String name) throws Exception {
		String id = postOk(a, "/api/v1/entities", "{\"name\":\"" + name + "\",\"entityType\":\"" + type + "\"}").get("id").asString();
		String base = "/api/v1/entities/" + id + "/items";
		postOk(a, base, "{\"kind\":\"CAPACITY\",\"name\":\"Team\",\"hours\":400}");
		postOk(a, base, "{\"kind\":\"COMMITMENT\",\"name\":\"Operations\",\"hours\":150}");
		postOk(a, base, "{\"kind\":\"INFLOW\",\"name\":\"Revenue\",\"amount\":50000}");
		postOk(a, base, "{\"kind\":\"OUTFLOW\",\"name\":\"Costs\",\"amount\":42000}");
		postOk(a, base, "{\"kind\":\"RESERVE\",\"name\":\"Cash reserve\",\"amount\":5000}");
		postOk(a, base, "{\"kind\":\"OBJECTIVE\",\"name\":\"Launch v2\",\"hours\":200,\"amount\":20000,\"priority\":\"HIGH\",\"targetDate\":\"2027-06-30\"}");
		postOk(a, base, "{\"kind\":\"OBJECTIVE\",\"name\":\"Hire team\",\"hours\":100,\"amount\":15000,\"priority\":\"HIGH\",\"targetDate\":\"2027-03-31\"}");
		postOk(a, base, "{\"kind\":\"RISK\",\"name\":\"Lose main client\",\"amount\":10000,\"probability\":0.2}");
		return id;
	}

	@Test
	void a_company_is_analyzed_by_the_same_engine_with_its_own_wording() throws Exception {
		Account a = newAccount("company");
		String entity = entityWithData(a, "COMPANY", "Acme Ltd");
		MODEL.plan(planOf("RISK_UNCERTAINTY_ANALYSIS", step("get_entity_summary", "{}"), step("prioritize_goals", "{\"fundingLimit\":30000}"),
				step("project_trajectory", "{\"months\":12,\"openingBalance\":10000}"), step("analyze_risk", "{}")));
		MODEL.explain(narrative("Acme is short of effort but profitable each month."));

		JsonNode r = analyze(a, "Is the company on a sustainable path?", "\"entityId\":\"" + entity + "\"");

		assertEquals("COMPANY", r.get("entityKind").asString());
		assertEquals("Acme Ltd", r.get("entityName").asString());
		JsonNode baseline = stepOf(r, "get_entity_summary").get("data").get("result").get("baseline");
		assertEquals(d("250.00"), baseline.get("available").decimalValue()); // 400 - 150
		assertEquals(d("300.00"), baseline.get("required").decimalValue());
		assertEquals(d("-50.00"), baseline.get("timeBalance").decimalValue());
		assertEquals(d("8000.00"), baseline.get("monthlyBalance").decimalValue());
		assertEquals(d("3000.00"), baseline.get("reserveGap").decimalValue());
		String firstFinding = stepOf(r, "get_entity_summary").get("data").get("result").get("baselineConflicts").get(0).get("explanation").asString();
		assertTrue(firstFinding.startsWith("Your objectives require 300 hours per week"), firstFinding);
		JsonNode register = stepOf(r, "analyze_risk").get("data").get("register");
		assertEquals(d("2000.00"), register.get("items").get(0).get("expectedMonthlyImpact").decimalValue()); // 0.2 x 10000
		assertEquals(d("6000.00"), register.get("expectedMonthlyBalance").decimalValue());
		JsonNode priorities = stepOf(r, "prioritize_goals").get("data");
		assertEquals(d("30000.00"), priorities.get("fundingLimit").decimalValue());
		JsonNode trajectory = stepOf(r, "project_trajectory").get("data");
		assertEquals(d("10000.00"), trajectory.get("openingBalance").decimalValue());
		assertFalse(trajectory.get("openingBalanceAssumed").asBoolean());
		assertEquals(13, trajectory.get("periods").size());
	}

	@Test
	void a_digital_platform_is_analyzed_with_platform_wording() throws Exception {
		Account a = newAccount("platform");
		String entity = entityWithData(a, "PLATFORM", "Pulse App");
		JsonNode r = analyze(a, "overview", "\"useAi\":false,\"entityId\":\"" + entity + "\"");
		assertEquals("PLATFORM", r.get("entityKind").asString());
		String text = stepOf(r, "get_entity_summary").get("data").get("result").get("baselineConflicts").get(0).get("explanation").asString();
		assertTrue(text.startsWith("Your initiatives require"), text);
	}

	@Test
	void a_conversation_about_a_company_records_its_decision_input_and_leaves_the_saved_entity_alone() throws Exception {
		Account a = newAccount("companychat");
		String entity = postOk(a, "/api/v1/entities", "{\"name\":\"Beta Inc\",\"entityType\":\"COMPANY\"}").get("id").asString();
		MODEL.extract(extraction(setSheet("MONTHLY_INFLOW", "50000", "50000 a month"), setSheet("WEEKLY_CAPACITY_HOURS", "400", "400 hours a week")));
		String c = conversation(a, entity);

		JsonNode turn = say(a, c, "Beta earns 50000 a month and the team has 400 hours a week");

		assertEquals("APPLIED", turn.get("extraction").get("status").asString());
		JsonNode s = sheet(a, c);
		assertKnown(fieldOf(s, "MONTHLY_INFLOW"), "50000");
		assertKnown(fieldOf(s, "WEEKLY_CAPACITY_HOURS"), "400");
		assertNotRecorded(fieldOf(s, "MONTHLY_OUTFLOW"));
		assertEquals(0, getOk(a, "/api/v1/entities/" + entity + "/items").size(), "the chat records the decision, it does not write the company's items");
		// A company objective of unknown size must not create a time deficit that nobody stated.
		MODEL.extract(extraction(setItem("OBJECTIVE", "Launch v2", "COST", "20000", "20000")));
		say(a, c, "We want to launch v2 which costs 20000");
		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false}");
		assertEquals("DECISION_INPUT", r.get("planSource").asString());
		assertEquals("COMPANY", r.get("entityKind").asString());
		JsonNode baseline = stepOf(r, "get_entity_summary").get("data").get("result").get("baseline");
		assertTrue(isNull(baseline.get("timeBalance")) || baseline.get("timeBalance").decimalValue().signum() >= 0,
				"an objective without hours cannot create a time deficit: " + baseline);
		assertTrue(isNull(baseline.get("monthlyBalance")), "expenses are not known, so there is no monthly balance: " + baseline);
	}

	/* ====================== decisions, history, reports ====================== */

	@Test
	void analyses_become_versions_of_a_decision_and_outcomes_are_compared_with_the_plan() throws Exception {
		Account a = newAccount("history");
		seedIndividual(a);
		MODEL.plan(SIMULATION);
		MODEL.explain(narrative("More capacity fixes the time shortage."));

		JsonNode first = analyze(a, "Should I extend my working week?", "\"decisionTitle\":\"Extend my week\"");
		String decision = first.get("decisionId").asString();
		assertEquals(1, first.get("version").asInt());
		JsonNode second = analyze(a, "Re-check after the change", "\"decisionId\":\"" + decision + "\"");
		assertEquals(2, second.get("version").asInt());
		assertEquals(2, getOk(a, "/api/v1/decisions/" + decision).get("analyses").size());

		JsonNode decided = postOk(a, "/api/v1/decisions/" + decision + "/decide", "{\"chosenAlternative\":\"More capacity\",\"rationale\":\"Needs the extra hours\"}");
		assertEquals("DECIDED", decided.get("status").asString());
		// The plan for the chosen alternative comes from the stored analysis: weekly time balance 5.00.
		JsonNode outcome = postOk(a, "/api/v1/decisions/" + decision + "/outcomes", "{\"metric\":\"WEEKLY_TIME_BALANCE\",\"actual\":3}");
		assertEquals(d("5.00"), outcome.get("planned").decimalValue());
		assertEquals(d("-2.00"), outcome.get("error").decimalValue());
		JsonNode accuracy = getOk(a, "/api/v1/decisions/accuracy");
		assertEquals(1, accuracy.get("comparableOutcomes").asInt());
		assertEquals(d("-2.00"), accuracy.get("rows").get(0).get("bias").decimalValue());
		assertEquals(d("2.00"), accuracy.get("rows").get(0).get("meanAbsoluteError").decimalValue());
		assertEquals("REVIEWED", postOk(a, "/api/v1/decisions/" + decision + "/review", "{}").get("status").asString());
	}

	@Test
	void outcomes_are_refused_before_a_decision_is_made_and_for_unknown_metrics() throws Exception {
		Account a = newAccount("outcomes");
		String decision = postOk(a, "/api/v1/decisions", "{\"title\":\"Pick a flat\"}").get("id").asString();
		MvcResult early = postRaw(a, "/api/v1/decisions/" + decision + "/outcomes", "{\"metric\":\"MONTHLY_BALANCE\",\"actual\":1}");
		assertEquals("DECISION_NOT_DECIDED", read(early).get("code").asString());
		postOk(a, "/api/v1/decisions/" + decision + "/decide", "{\"chosenAlternative\":\"Flat A\"}");
		MvcResult bad = postRaw(a, "/api/v1/decisions/" + decision + "/outcomes", "{\"metric\":\"HAPPINESS\",\"actual\":1}");
		assertEquals("INVALID_METRIC", read(bad).get("code").asString());
		MvcResult noPlan = postRaw(a, "/api/v1/decisions/" + decision + "/outcomes", "{\"metric\":\"MONTHLY_BALANCE\",\"actual\":1}");
		assertEquals(201, noPlan.getResponse().getStatus());
		assertTrue(read(noPlan).get("planned").isNull(), "no stored plan exists, so none is invented");
		assertEquals(0, getOk(a, "/api/v1/decisions/accuracy").get("comparableOutcomes").asInt());
	}

	@Test
	void reports_contain_exactly_the_stored_numbers_and_escape_user_text() throws Exception {
		Account a = newAccount("report");
		seedIndividual(a);
		createGoal(a, "<script>alert(1)</script>", "2027-06-30", "1", "0");
		MODEL.plan(planOf("GOAL_OPTIMIZATION_PRIORITIZATION", step("get_entity_summary", "{}"), step("prioritize_goals", "{}"), step("build_report", "{}")));
		MODEL.explain(narrative("The plan is short of time.", "The weekly time balance is -6.00 h."));
		JsonNode analysis = analyze(a, "Report on my plan", "");
		String id = analysis.get("analysisId").asString();
		BigDecimal stored = stepOf(analysis, "get_entity_summary").get("data").get("result").get("baseline").get("timeBalance").decimalValue();

		JsonNode report = getOk(a, "/api/v1/agent/analyses/" + id + "/report");
		String row = null;
		for (JsonNode section : report.get("sections")) {
			for (JsonNode r : section.get("rows")) {
				if (r.get("label").asString().equals("Weekly time balance")) row = r.get("value").asString();
			}
		}
		assertEquals(stored.toPlainString() + " h", row);
		assertTrue(report.get("insights").toString().contains("Time is short"));

		MvcResult html = getRaw(a, "/api/v1/agent/analyses/" + id + "/report?format=html");
		String page = html.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		assertTrue(html.getResponse().getContentType().startsWith("text/html"));
		assertTrue(html.getResponse().getHeader("Content-Security-Policy").contains("default-src 'none'"));
		assertFalse(page.contains("<script>alert(1)</script>"), "user text must be escaped");
		assertTrue(page.contains("&lt;script&gt;"));
		assertTrue(page.contains(stored.toPlainString()));

		MvcResult csv = getRaw(a, "/api/v1/agent/analyses/" + id + "/report?format=csv");
		assertTrue(csv.getResponse().getContentType().startsWith("text/csv"));
		assertTrue(csv.getResponse().getContentAsString().startsWith("section,label,value"));
		assertTrue(csv.getResponse().getContentAsString().contains(stored.toPlainString()));
	}

	/* ====================== Scenario F: isolation ====================== */

	@Test
	void another_account_cannot_reach_analyses_decisions_entities_or_reports() throws Exception {
		Account a = newAccount("ownerA");
		Account b = newAccount("ownerB");
		seedIndividual(a);
		String entity = entityWithData(a, "COMPANY", "Private Co");
		MODEL.plan(SIMULATION);
		JsonNode analysis = analyze(a, "overview", "\"decisionTitle\":\"Private decision\"");
		String id = analysis.get("analysisId").asString();
		String decision = analysis.get("decisionId").asString();

		for (String path : List.of("/api/v1/agent/analyses/" + id, "/api/v1/agent/analyses/" + id + "/report",
				"/api/v1/agent/analyses/" + id + "/report?format=csv", "/api/v1/decisions/" + decision, "/api/v1/entities/" + entity,
				"/api/v1/entities/" + entity + "/items")) {
			assertEquals(404, getRaw(b, path).getResponse().getStatus(), path);
		}
		assertEquals(404, postRaw(b, "/api/v1/decisions/" + decision + "/decide", "{\"chosenAlternative\":\"x\"}").getResponse().getStatus());
		assertEquals(404, postRaw(b, "/api/v1/agent/analyze", "{\"objective\":\"x\",\"entityId\":\"" + entity + "\"}").getResponse().getStatus());
		assertEquals(404, postRaw(b, "/api/v1/agent/analyze", "{\"objective\":\"x\",\"decisionId\":\"" + decision + "\"}").getResponse().getStatus());
		assertEquals(0, getOk(b, "/api/v1/agent/analyses").size());
		assertEquals(0, getOk(b, "/api/v1/decisions").size());
		assertEquals(0, getOk(b, "/api/v1/entities").size());

		// B's analysis never contains A's data.
		JsonNode mine = analyze(b, "overview", "\"useAi\":false");
		assertFalse(mine.toString().contains("Thesis"));
		assertTrue(isNull(stepOf(mine, "get_entity_summary").get("data").get("result").get("baseline").get("required")),
				"B has no goals: the time they need is unknown, and A's goals never show up");
	}

	@Test
	void the_capability_contract_is_honest_about_what_is_available() throws Exception {
		Account a = newAccount("contract");
		JsonNode contract = getOk(a, "/api/v1/agent/capabilities");
		assertEquals("1.1.0", contract.get("contractVersion").asString());
		assertEquals(9, contract.get("capabilities").size());
		Set<String> registered = new TreeSet<>();
		contract.get("tools").forEach(t -> registered.add(t.get("name").asString()));
		for (JsonNode c : contract.get("capabilities")) {
			if (c.get("status").asString().equals("IMPLEMENTED") || c.get("status").asString().equals("PARTIALLY_IMPLEMENTED")) {
				for (JsonNode t : c.get("tools")) {
					assertTrue(registered.contains(t.asString()), c.get("id").asString() + " lists an unregistered tool " + t);
				}
			}
		}
		for (JsonNode t : contract.get("tools")) {
			assertFalse(t.get("mutating").asBoolean(), "plan tools never mutate data: " + t.get("name"));
		}
	}
}
