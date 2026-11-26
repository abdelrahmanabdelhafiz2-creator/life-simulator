package com.novaris.lifesimulator;

import static com.novaris.lifesimulator.testsupport.ScriptedModel.NOTHING;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.extraction;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.narrative;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.setSheet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;
import com.novaris.lifesimulator.testsupport.ScriptedModel.Task;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;

/**
 * Analyze now: the analysis runs on the latest persisted decision input of a conversation (not on the last chat message),
 * for whatever is recorded, and says plainly what could not be calculated. The cases below are the confirmed defects of
 * the earlier engine: an unknown value used to count as zero and produced a surplus, a deficit or a projection nobody asked for.
 */
class AnalyzeNowIntegrationTests extends AgentIntegrationTestBase {

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private String url(String conversation, String tail) {
		return "/api/v1/agent/conversations/" + conversation + "/decision-input" + tail;
	}

	private static String set(String field, String number) {
		return "{\"field\":\"" + field + "\",\"action\":\"SET\",\"number\":" + number + ",\"certainty\":\"CONFIRMED\"}";
	}

	/** Records figures by hand (no AI), against the current version of the sheet. */
	private JsonNode record(Account a, String c, String... edits) throws Exception {
		long version = sheet(a, c).get("version").asLong();
		return putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"edits\":[" + String.join(",", edits) + "]}");
	}

	private JsonNode addItem(Account a, String c, String kind, String name) throws Exception {
		long version = sheet(a, c).get("version").asLong();
		return putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"addItems\":[{\"kind\":\"" + kind + "\",\"name\":\"" + name + "\"}]}");
	}

	private JsonNode recordItem(Account a, String c, JsonNode itemOfSheet, String... fieldsAndNumbers) throws Exception {
		long version = sheet(a, c).get("version").asLong();
		List<String> edits = new ArrayList<>();
		for (int i = 0; i < fieldsAndNumbers.length; i += 2) {
			edits.add("{\"itemId\":\"" + itemOfSheet.get("id").asString() + "\",\"field\":\"" + fieldsAndNumbers[i] + "\",\"action\":\"SET\",\"number\":"
					+ fieldsAndNumbers[i + 1] + "}");
		}
		return putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"edits\":[" + String.join(",", edits) + "]}");
	}

	private JsonNode analyzeNow(Account a, String c, String extra) throws Exception {
		return postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false" + (extra.isEmpty() ? "" : "," + extra) + "}");
	}

	private static JsonNode stepOf(JsonNode analysis, String tool) {
		for (JsonNode s : analysis.get("steps")) {
			if (s.get("tool").asString().equals(tool)) return s;
		}
		throw new AssertionError("no step " + tool + " in " + analysis.get("steps"));
	}

	private static boolean hasStep(JsonNode analysis, String tool) {
		for (JsonNode s : analysis.get("steps")) {
			if (s.get("tool").asString().equals(tool)) return true;
		}
		return false;
	}

	private static JsonNode baseline(JsonNode analysis) {
		return stepOf(analysis, "get_entity_summary").get("data").get("result").get("baseline");
	}

	private static List<String> conflictTypes(JsonNode analysis) {
		List<String> types = new ArrayList<>();
		stepOf(analysis, "get_entity_summary").get("data").get("result").get("baselineConflicts").forEach(c -> types.add(c.get("type").asString()));
		return types;
	}

	private static String metric(JsonNode analysis, String key) {
		for (JsonNode m : analysis.get("coverage").get("metrics")) {
			if (key.equals(m.get("key").asString())) return m.get("status").asString();
		}
		throw new AssertionError("no metric " + key);
	}

	private static boolean isNull(JsonNode n) {
		return n == null || n.isNull() || n.isMissingNode();
	}

	/* ====================== the confirmed defects ====================== */

	@Test
	void expenses_alone_do_not_create_a_budget_constraint_a_balance_or_a_projection() throws Exception {
		Account a = newAccount("expenseonly");
		String c = conversation(a, null);
		record(a, c, set("MONTHLY_OUTFLOW", "1800"));

		JsonNode r = analyzeNow(a, c, "\"objective\":\"What happens over the next five years?\"");

		assertEquals("DECISION_INPUT", r.get("planSource").asString());
		assertEquals("PARTIAL", r.get("status").asString());
		assertTrue(isNull(baseline(r).get("monthlyBalance")), "income is unknown, so there is no balance: " + baseline(r));
		assertTrue(isNull(baseline(r).get("reserveGap")), baseline(r).toString());
		assertEquals(List.of(), conflictTypes(r), "an unknown income must not make 1800 of expenses a budget constraint");
		assertFalse(hasStep(r, "project_trajectory"), "a word in the objective is not a reason to project money nobody gave");
		assertFalse(hasStep(r, "analyze_risk"));
		assertEquals("AVAILABLE", metric(r, "MONTHLY_OUTFLOW"));
		assertEquals("UNAVAILABLE", metric(r, "MONTHLY_INFLOW"));
		assertEquals("UNAVAILABLE", metric(r, "MONTHLY_BALANCE"));
		assertTrue(r.get("coverage").get("unknownInputs").toString().contains("Monthly income"), r.get("coverage").toString());
		assertFalse(r.get("narrative").get("content").toString().toLowerCase().contains("surplus"));
	}

	@Test
	void income_alone_does_not_create_a_surplus_or_a_twelve_month_projection() throws Exception {
		Account a = newAccount("incomeonly");
		String c = conversation(a, null);
		record(a, c, set("MONTHLY_INFLOW", "3200"));

		JsonNode r = analyzeNow(a, c, "");

		assertEquals("PARTIAL", r.get("status").asString());
		assertTrue(isNull(baseline(r).get("monthlyBalance")), "expenses are unknown, so the balance is unknown, not 3200: " + baseline(r));
		assertEquals(List.of(), conflictTypes(r));
		assertFalse(hasStep(r, "project_trajectory"), "no twelve months of invented savings");
		assertEquals("AVAILABLE", metric(r, "MONTHLY_INFLOW"));
		assertEquals("UNAVAILABLE", metric(r, "MONTHLY_BALANCE"));
		assertFalse(r.get("narrative").get("content").toString().toLowerCase().contains("surplus"));
	}

	@Test
	void a_company_objective_alone_does_not_create_a_time_deficit() throws Exception {
		Account a = newAccount("objonly");
		String entity = postOk(a, "/api/v1/entities", "{\"name\":\"Gamma Ltd\",\"entityType\":\"COMPANY\"}").get("id").asString();
		String c = conversation(a, entity);
		JsonNode withItem = addItem(a, c, "OBJECTIVE", "Launch v2");
		recordItem(a, c, itemOf(withItem, "OBJECTIVE", "Launch v2"), "COST", "20000");

		JsonNode r = analyzeNow(a, c, "");

		assertEquals("COMPANY", r.get("entityKind").asString());
		assertEquals("PARTIAL", r.get("status").asString());
		assertFalse(conflictTypes(r).contains("TIME_DEFICIT"), "the capacity and the hours are unknown: " + conflictTypes(r));
		assertTrue(isNull(baseline(r).get("timeBalance")), baseline(r).toString());
		assertEquals("UNAVAILABLE", metric(r, "WEEKLY_TIME_BALANCE"));
		assertEquals("PARTIAL", metric(r, "WEEKLY_TIME_REQUIRED"), "the goal exists but has no hours yet, so the need is a lower bound");
		assertEquals("AVAILABLE", metric(r, "OBJECTIVE_COST"));
		assertEquals(0, getOk(a, "/api/v1/entities/" + entity + "/items").size(), "the analysis never writes the company's saved items");
	}

	@Test
	void an_explicit_zero_income_is_a_known_value_and_gives_a_real_balance() throws Exception {
		Account a = newAccount("zeroincome");
		String c = conversation(a, null);
		record(a, c, set("MONTHLY_INFLOW", "0"), set("MONTHLY_OUTFLOW", "1800"));

		JsonNode r = analyzeNow(a, c, "");

		assertEquals(d("-1800.00"), baseline(r).get("monthlyBalance").decimalValue(), "no income and 1800 of expenses: -1800, a real figure");
		assertEquals("AVAILABLE", metric(r, "MONTHLY_BALANCE"));
		assertTrue(conflictTypes(r).contains("BUDGET_CONSTRAINT"), conflictTypes(r).toString());
	}

	@Test
	void a_figure_marked_not_applicable_counts_as_nothing_and_says_so() throws Exception {
		Account a = newAccount("notapplicable");
		String c = conversation(a, null);
		record(a, c, set("MONTHLY_INFLOW", "1000"),
				"{\"field\":\"MONTHLY_OUTFLOW\",\"action\":\"MARK_NOT_APPLICABLE\"}");

		JsonNode r = analyzeNow(a, c, "");

		assertEquals(d("1000.00"), baseline(r).get("monthlyBalance").decimalValue());
		assertTrue(r.get("coverage").get("assumptions").toString().contains("not applicable"), r.get("coverage").get("assumptions").toString());
	}

	@Test
	void a_complete_decision_input_gives_a_completed_analysis_with_the_savings_target_disclosed() throws Exception {
		Account a = newAccount("complete");
		String c = conversation(a, null);
		JsonNode withGoal = addItem(a, c, "OBJECTIVE", "Finish thesis");
		recordItem(a, c, itemOf(withGoal, "OBJECTIVE", "Finish thesis"), "HOURS_PER_WEEK", "10", "COST", "500");
		record(a, c, set("WEEKLY_CAPACITY_HOURS", "40"), set("MONTHLY_INFLOW", "3000"), set("MONTHLY_OUTFLOW", "1800"));

		JsonNode r = analyzeNow(a, c, "");

		assertEquals("COMPLETED", r.get("status").asString());
		assertEquals(d("30.00"), baseline(r).get("timeBalance").decimalValue());
		assertEquals(d("1200.00"), baseline(r).get("monthlyBalance").decimalValue());
		for (String core : List.of("WEEKLY_TIME_AVAILABLE", "WEEKLY_TIME_REQUIRED", "WEEKLY_TIME_BALANCE", "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE")) {
			assertEquals("AVAILABLE", metric(r, core), core);
		}
		assertTrue(r.get("coverage").get("assumptions").toString().contains("measured against 0"), "no savings target was recorded, and the analysis says so");
		assertFalse(r.get("coverage").toString().toLowerCase().contains("confidence"), "counts, never a confidence percentage");
	}

	@Test
	void alternatives_come_only_from_figures_the_user_gave_and_one_without_figures_is_listed_not_simulated() throws Exception {
		Account a = newAccount("alternatives");
		String c = conversation(a, null);
		long version = sheet(a, c).get("version").asLong();
		JsonNode withItems = putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"addItems\":[{\"kind\":\"ALTERNATIVE\",\"name\":\"New job\"},{\"kind\":\"ALTERNATIVE\",\"name\":\"Stay\"}]}");
		recordItem(a, c, itemOf(withItems, "ALTERNATIVE", "New job"), "NEW_MONTHLY_INFLOW", "4000");
		record(a, c, set("MONTHLY_INFLOW", "3000"), set("MONTHLY_OUTFLOW", "1800"), set("WEEKLY_CAPACITY_HOURS", "40"));

		JsonNode r = analyzeNow(a, c, "");

		JsonNode scenarios = stepOf(r, "run_simulation").get("data").get("scenarios");
		assertEquals(1, scenarios.size(), "only the alternative with figures is simulated");
		assertEquals("New job", scenarios.get(0).get("name").asString());
		assertEquals(d("2200.00"), scenarios.get(0).get("metrics").get("monthlyBalance").decimalValue());
		assertTrue(hasStep(r, "compare_alternatives"));
		assertTrue(r.get("assumptions").toString().contains("No figures are recorded yet for: Stay"), r.get("assumptions").toString());
		assertEquals("ADVANCED_DECISION_INTELLIGENCE", r.get("capability").asString());
	}

	/* ====================== latest state, not last message ====================== */

	@Test
	void analyze_now_uses_the_recorded_decision_and_never_the_last_chat_message() throws Exception {
		Account a = newAccount("latest");
		String c = conversation(a, null);
		MODEL.extract(extraction(setSheet("MONTHLY_INFLOW", "3200", "3200"), setSheet("MONTHLY_OUTFLOW", "1800", "1800")));
		say(a, c, "I earn 3200 a month and spend 1800");
		MODEL.extract(NOTHING);
		say(a, c, "thanks, that is all for now");

		JsonNode r = analyzeNow(a, c, "");

		assertEquals(d("1400.00"), baseline(r).get("monthlyBalance").decimalValue());
		assertEquals("Analysis of what is recorded", r.get("objective").asString(), "the last chat message is not the objective");
		assertFalse(r.toString().contains("thanks, that is all"), "the transcript never reaches the engine or the result");

		record(a, c, "{\"field\":\"MONTHLY_OUTFLOW\",\"action\":\"SET\",\"number\":1900}");
		JsonNode typed = analyzeNow(a, c, "\"objective\":\"Can I afford a bigger flat?\"");
		assertEquals("Can I afford a bigger flat?", typed.get("objective").asString());
		assertEquals(d("1300.00"), baseline(typed).get("monthlyBalance").decimalValue(), "a manual edit is part of the analysis");

		long version = sheet(a, c).get("version").asLong();
		putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"objective\":\"Should I take the weekend job?\"}");
		assertEquals("Should I take the weekend job?", analyzeNow(a, c, "").get("objective").asString(), "the objective of the decision input is used when none is typed");
	}

	@Test
	void an_analysis_records_which_version_it_used_and_is_marked_outdated_when_the_inputs_change() throws Exception {
		Account a = newAccount("stale");
		String c = conversation(a, null);
		record(a, c, set("MONTHLY_INFLOW", "3000"), set("MONTHLY_OUTFLOW", "1800"));
		JsonNode sheet = sheet(a, c);

		JsonNode first = analyzeNow(a, c, "");

		assertEquals(sheet.get("id").asString(), first.get("decisionInputId").asString());
		assertEquals(sheet.get("version").asLong(), first.get("decisionInputVersion").asLong());
		assertFalse(first.get("stale").asBoolean());
		String id = first.get("analysisId").asString();
		assertFalse(getOk(a, "/api/v1/agent/analyses/" + id).get("stale").asBoolean());

		// Changing only the wording of the objective does not change anything the engine calculated from.
		long version = sheet(a, c).get("version").asLong();
		putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"objective\":\"A new wording\"}");
		assertFalse(getOk(a, "/api/v1/agent/analyses/" + id).get("stale").asBoolean(), "an objective sentence is not an input of the calculation");

		record(a, c, set("MONTHLY_OUTFLOW", "2100"));
		JsonNode outdated = getOk(a, "/api/v1/agent/analyses/" + id);
		assertTrue(outdated.get("stale").asBoolean());
		assertTrue(outdated.get("staleReason").asString().contains("decision inputs changed"), outdated.get("staleReason").asString());
		assertEquals(first.get("steps"), outdated.get("steps"), "an old analysis stays exactly as it was produced; only the outdated flag is added");

		JsonNode second = analyzeNow(a, c, "");
		assertNotEquals(id, second.get("analysisId").asString());
		assertFalse(second.get("stale").asBoolean());
		assertTrue(second.get("decisionInputVersion").asLong() > first.get("decisionInputVersion").asLong());
		assertEquals(d("900.00"), baseline(second).get("monthlyBalance").decimalValue());
		assertEquals(d("1200.00"), baseline(first).get("monthlyBalance").decimalValue());
		assertTrue(getOk(a, "/api/v1/agent/analyses/" + id).get("stale").asBoolean(), "the first analysis is still outdated");
	}

	@Test
	void an_analysis_of_the_saved_plan_is_marked_outdated_when_the_plan_changes() throws Exception {
		Account a = newAccount("planstale");
		createGoal(a, "Learn guitar", "2027-06-30", "5", "0");
		JsonNode first = postOk(a, "/api/v1/agent/analyze", "{\"objective\":\"overview\",\"useAi\":false}");
		String id = first.get("analysisId").asString();
		assertFalse(getOk(a, "/api/v1/agent/analyses/" + id).get("stale").asBoolean());

		createGoal(a, "Read more", "2027-07-30", "3", "0");

		JsonNode outdated = getOk(a, "/api/v1/agent/analyses/" + id);
		assertTrue(outdated.get("stale").asBoolean());
		assertTrue(outdated.get("staleReason").asString().contains("saved plan changed"), outdated.get("staleReason").asString());
	}

	/* ====================== pending extractions ====================== */

	@Test
	void analyze_now_first_gives_unread_messages_another_chance() throws Exception {
		Account a = newAccount("pending");
		AtomicBoolean down = new AtomicBoolean(true);
		AtomicInteger extractCalls = new AtomicInteger();
		MODEL.extractWith(b -> {
			extractCalls.incrementAndGet();
			return down.get() ? Reply.error(503, "high demand") : Reply.chat(extraction(setSheet("MONTHLY_INFLOW", "3200", "3200"), setSheet("MONTHLY_OUTFLOW", "1800", "1800")));
		});
		MODEL.explain(narrative("The recorded figures were analysed."));
		String c = conversation(a, null);
		// One coordinated request per message: while the provider is down the message is kept but not understood.
		assertEquals(502, postRaw(a, "/api/v1/agent/conversations/" + c + "/messages", "{\"message\":\"I earn 3200 a month and spend 1800\"}").getResponse().getStatus());
		assertEquals(1, sheet(a, c).get("sync").get("failed").asInt());

		// Still down: the analysis runs on what is recorded (nothing) and tells the person the message was not read.
		JsonNode stillDown = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\"}");
		assertTrue(stillDown.get("warnings").toString().contains("could not be understood yet"), stillDown.get("warnings").toString());
		assertTrue(isNull(baseline(stillDown).get("monthlyBalance")));

		// The provider is back: Analyze now reads the waiting message first, then analyzes the updated record.
		down.set(false);
		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\"}");
		assertEquals(d("1400.00"), baseline(r).get("monthlyBalance").decimalValue());
		assertFalse(r.get("warnings").toString().contains("could not be understood yet"), r.get("warnings").toString());
		assertEquals(0, sheet(a, c).get("sync").get("failed").asInt());
		assertEquals("DECISION_INPUT", r.get("planSource").asString());
		assertEquals("AI", r.get("narrative").get("source").asString());
		assertEquals(0, MODEL.count(Task.PLAN), "no model plans an analysis built from the decision input");
	}

	@Test
	void asking_for_no_ai_reads_nothing_and_makes_no_request() throws Exception {
		Account a = newAccount("noaipending");
		MODEL.extractWith(b -> Reply.error(503, "high demand"));
		String c = conversation(a, null);
		assertEquals(502, postRaw(a, "/api/v1/agent/conversations/" + c + "/messages", "{\"message\":\"I earn 3200 a month\"}").getResponse().getStatus());
		int before = LLM.chatRequests().size();

		JsonNode r = analyzeNow(a, c, "");

		assertEquals(before, LLM.chatRequests().size(), "useAi=false makes no provider request, not even to catch up");
		assertTrue(r.get("warnings").toString().contains("could not be understood yet"));
		assertFalse(r.get("provider").get("providerUsed").asBoolean());
	}

	@Test
	void a_saved_company_objective_without_hours_is_a_lower_bound_and_never_a_deficit() throws Exception {
		Account a = newAccount("savedobjective");
		String entity = postOk(a, "/api/v1/entities", "{\"name\":\"Delta Ltd\",\"entityType\":\"COMPANY\"}").get("id").asString();
		postOk(a, "/api/v1/entities/" + entity + "/items", "{\"kind\":\"CAPACITY\",\"name\":\"Team\",\"hours\":400}");
		JsonNode objective = postOk(a, "/api/v1/entities/" + entity + "/items", "{\"kind\":\"OBJECTIVE\",\"name\":\"Launch v2\"}");
		assertTrue(isNull(objective.get("hours")), "an objective saved without hours keeps no hours: not 0");
		assertTrue(isNull(objective.get("amount")), "and no cost: not 0");

		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"entityId\":\"" + entity + "\",\"useAi\":false}");

		assertEquals("PARTIAL", r.get("status").asString());
		assertEquals(d("400.00"), baseline(r).get("available").decimalValue());
		assertFalse(conflictTypes(r).contains("TIME_DEFICIT"));
		assertEquals("PARTIAL", metric(r, "WEEKLY_TIME_REQUIRED"));
		assertTrue(r.get("coverage").get("unknownInputs").toString().contains("Weekly hours of: Launch v2"), r.get("coverage").get("unknownInputs").toString());
	}

	@Test
	void the_report_of_a_partial_analysis_shows_what_was_not_calculated_and_never_a_made_up_figure() throws Exception {
		Account a = newAccount("partialreport");
		String c = conversation(a, null);
		JsonNode withGoal = addItem(a, c, "OBJECTIVE", "Finish thesis");
		recordItem(a, c, itemOf(withGoal, "OBJECTIVE", "Finish thesis"), "HOURS_PER_WEEK", "10");
		long version = sheet(a, c).get("version").asLong();
		JsonNode withRisk = putOk(a, url(c, ""), "{\"expectedVersion\":" + version + ",\"addItems\":[{\"kind\":\"RISK\",\"name\":\"Extra shifts\"}]}");
		recordItem(a, c, itemOf(withRisk, "RISK", "Extra shifts"), "WEEKLY_HOURS_IMPACT", "5", "PROBABILITY", "0.5");
		record(a, c, set("WEEKLY_CAPACITY_HOURS", "40"));
		String steps = "[{\"tool\":\"get_entity_summary\",\"args\":{}},{\"tool\":\"prioritize_goals\",\"args\":{}},{\"tool\":\"project_trajectory\",\"args\":{\"months\":3}},"
				+ "{\"tool\":\"analyze_risk\",\"args\":{}},{\"tool\":\"build_report\",\"args\":{}}]";

		JsonNode r = analyzeNow(a, c, "\"steps\":" + steps);

		assertEquals("DIRECT", r.get("planSource").asString());
		assertTrue(isNull(baseline(r).get("monthlyBalance")));
		String id = r.get("analysisId").asString();
		JsonNode report = getOk(a, "/api/v1/agent/analyses/" + id + "/report");
		String balance = null;
		String inflow = null;
		String cost = null;
		String required = null;
		for (JsonNode section : report.get("sections")) {
			for (JsonNode row : section.get("rows")) {
				if (row.get("label").asString().equals("Monthly balance")) balance = row.get("value").asString();
				if (row.get("label").asString().equals("Monthly inflow")) inflow = row.get("value").asString();
				if (row.get("label").asString().equals("Active objective cost")) cost = row.get("value").asString();
				if (row.get("label").asString().equals("Required by active objectives")) required = row.get("value").asString();
			}
		}
		assertEquals("-", balance, "an unknown balance is a dash in the report, not 0.00");
		assertEquals("-", inflow);
		assertEquals("0.00 (at least)", cost, "the goal has no recorded cost: the sum is only a lower bound and the report says so");
		assertEquals("10.00 h", required, "every goal has its hours, so this figure is complete and carries no qualifier");
		assertTrue(report.get("limitations").toString().contains("Not calculated, because it was not recorded"), report.get("limitations").toString());
		assertTrue(report.get("limitations").toString().contains("Monthly income"), report.get("limitations").toString());
		assertFalse(report.get("insights").toString().contains("Money is short"), "no insight is written about a balance that could not be calculated");
		assertEquals(200, getRaw(a, "/api/v1/agent/analyses/" + id + "/report?format=csv").getResponse().getStatus());
		MvcResult html = getRaw(a, "/api/v1/agent/analyses/" + id + "/report?format=html");
		assertEquals(200, html.getResponse().getStatus());
		assertTrue(html.getResponse().getContentAsString().contains("(at least)"));
	}

	/* ====================== limits and ownership ====================== */

	@Test
	void chat_and_analyze_accept_the_same_length_of_text() throws Exception {
		Account a = newAccount("lengths");
		String c = conversation(a, null);
		String long3900 = "word ".repeat(780).trim();
		String long4000 = "word ".repeat(801).substring(0, 4000);

		assertEquals(200, postRaw(a, "/api/v1/agent/conversations/" + c + "/messages", "{\"message\":" + json.writeValueAsString(long3900) + "}").getResponse().getStatus());
		assertEquals(200, postRaw(a, "/api/v1/agent/conversations/" + c + "/messages", "{\"message\":" + json.writeValueAsString(long4000) + "}").getResponse().getStatus());
		assertEquals(200, postRaw(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false,\"objective\":" + json.writeValueAsString(long4000) + "}").getResponse().getStatus());
		assertEquals(200, postRaw(a, "/api/v1/agent/analyze", "{\"useAi\":false,\"objective\":" + json.writeValueAsString(long3900) + "}").getResponse().getStatus());

		String tooLong = long4000 + "x";
		assertEquals(400, postRaw(a, "/api/v1/agent/conversations/" + c + "/messages", "{\"message\":" + json.writeValueAsString(tooLong) + "}").getResponse().getStatus());
		assertEquals(400, postRaw(a, "/api/v1/agent/analyze", "{\"useAi\":false,\"objective\":" + json.writeValueAsString(tooLong) + "}").getResponse().getStatus());
	}

	@Test
	void another_account_cannot_analyze_a_conversation_it_does_not_own() throws Exception {
		Account a = newAccount("ownerA");
		Account b = newAccount("ownerB");
		String c = conversation(a, null);
		record(a, c, set("MONTHLY_INFLOW", "3200"));

		MvcResult r = postRaw(b, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false}");

		assertEquals(404, r.getResponse().getStatus());
		assertFalse(read(r).toString().contains("3200"));
	}

	@Test
	void a_conversation_and_an_entity_of_different_kinds_are_refused() throws Exception {
		Account a = newAccount("mismatch");
		String entity = postOk(a, "/api/v1/entities", "{\"name\":\"Acme\",\"entityType\":\"COMPANY\"}").get("id").asString();
		String personal = conversation(a, null);

		MvcResult r = postRaw(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + personal + "\",\"entityId\":\"" + entity + "\",\"useAi\":false}");

		assertEquals(400, r.getResponse().getStatus());
		assertEquals("ENTITY_MISMATCH", read(r).get("code").asString());
	}

	@Test
	void an_empty_decision_input_can_still_be_analyzed_and_says_what_is_needed() throws Exception {
		Account a = newAccount("emptysheet");
		String c = conversation(a, null);

		JsonNode r = analyzeNow(a, c, "");

		assertEquals("PARTIAL", r.get("status").asString());
		assertEquals("DECISION_INPUT", r.get("planSource").asString());
		assertTrue(isNull(baseline(r).get("monthlyBalance")));
		assertTrue(isNull(baseline(r).get("timeBalance")));
		assertTrue(r.get("missingInformation").size() > 0, "it tells the person what would make a calculation possible");
		for (JsonNode m : r.get("coverage").get("metrics")) {
			if (m.get("key").asString().startsWith("MONTHLY_") || m.get("key").asString().startsWith("WEEKLY_")) {
				assertEquals("UNAVAILABLE", m.get("status").asString(), m.get("key").asString());
			}
		}
	}
}
