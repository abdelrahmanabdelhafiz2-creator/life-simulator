package com.novaris.lifesimulator;

import static com.novaris.lifesimulator.testsupport.ScriptedModel.NOTHING;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.change;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.extraction;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.turnAnswer;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.service.agent.AgentTaskService;
import com.novaris.lifesimulator.service.agent.AgentTurnProcessor;
import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;
import com.novaris.lifesimulator.testsupport.ScriptedModel.Task;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;

/**
 * The complete Agent lifecycle against the scripted fake model (no real provider): conversation initialisation, one
 * coordinated structured request per message, incremental extraction into the backend-owned record, corrections,
 * ambiguity, conflicts, the engine input contract of Analyze now, snapshots and outdated results, durable background
 * tasks (slow answers, polling, duplicates, restart recovery, repeated delivery) and failure handling. The model's answers
 * are written by these tests; they prove what Life Simulator does with them, not how a real model behaves.
 */
class AgentLifecycleIntegrationTests extends AgentIntegrationTestBase {

	static final String FIRST = "I want to save 20,000 EGP within ten months. My monthly income is 15,000 EGP, and my monthly expenses are 9,000 EGP.";
	static final String SECOND = "I currently have 5,000 EGP in savings.";

	@Autowired AgentTaskService tasks;
	@Autowired AgentTurnProcessor processor;

	private static String path(String c, String rest) {
		return "/api/v1/agent/conversations/" + c + rest;
	}

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static String sheetField(String field, String value, String period, boolean correction, String evidence) {
		return change("SHEET", null, field, "SET", value, period, "CONFIRMED", correction, evidence);
	}

	/** What a model would answer to the first message of the savings example. */
	private static String firstAnswer() {
		return firstAnswerWithoutQuestions().replace("\"clarificationQuestions\":[]", "\"clarificationQuestions\":[\"How much do you have saved already?\"]");
	}

	private static String firstAnswerWithoutQuestions() {
		return turnAnswer("I understand you want to save 20,000 EGP within ten months, with 15,000 EGP income and 9,000 EGP expenses each month. How much do you have saved already?",
				"Save 20,000 EGP within ten months", "SAVINGS_GOAL", "EGP",
				sheetField("SAVINGS_TARGET", "20000", null, false, "save 20,000 EGP"),
				sheetField("HORIZON_MONTHS", "10", null, false, "within ten months"),
				sheetField("MONTHLY_INFLOW", "15000", "MONTH", false, "monthly income is 15,000 EGP"),
				sheetField("MONTHLY_OUTFLOW", "9000", "MONTH", false, "monthly expenses are 9,000 EGP"));
	}

	private static String secondAnswer() {
		return turnAnswer("Thanks, I added your current savings of 5,000 EGP. Everything needed is recorded; you can press Analyze now.", null, null, "EGP",
				sheetField("OPENING_BALANCE", "5000", null, false, "5,000 EGP in savings"));
	}

	private JsonNode stepOf(JsonNode analysis, String tool) {
		for (JsonNode s : analysis.get("steps")) {
			if (tool.equals(s.get("tool").asString())) {
				return s;
			}
		}
		throw new AssertionError("no step " + tool + " in " + analysis.get("steps"));
	}

	/* ===================== B. conversation initialisation ===================== */

	@Test
	void a_new_conversation_is_initialised_with_the_master_prompt_and_an_empty_record_without_any_model_request() throws Exception {
		Account a = newAccount("init");
		JsonNode created = postOk(a, "/api/v1/agent/conversations", "{}");
		String c = created.get("id").asString();

		assertEquals("3.0.0", created.get("masterPromptVersion").asString());
		assertEquals(0, LLM.chatRequests().size(), "opening a conversation needs no AI greeting");
		assertEquals(1, jdbc.queryForObject("select count(*) from decision_inputs where conversation_id = ?::uuid", Integer.class, c),
				"the decision record exists from the start");
		assertTrue(jdbc.queryForObject("select initialized_at is not null and length(master_prompt_fingerprint) = 64 from agent_conversations where id = ?::uuid",
				Boolean.class, c));
		JsonNode s = sheet(a, c);
		assertEquals(0, s.get("version").asLong());
		for (JsonNode f : s.get("fields")) {
			assertEquals("NOT_SUPPLIED", f.get("state").asString(), "every field starts as not recorded: " + f);
		}
	}

	/* ============ C to H. the savings example, end to end ============ */

	@Test
	void the_savings_example_runs_end_to_end_with_incremental_extraction_and_an_explicit_analyze_now() throws Exception {
		Account a = newAccount("savings");
		String c = conversation(a, null);

		// C. First message: one coordinated request; the facts are recorded, current savings stay UNKNOWN (never 0).
		MODEL.turnWith(b -> Reply.chat(firstAnswer()));
		JsonNode t1 = say(a, c, FIRST);
		assertEquals(1, MODEL.count(Task.TURN));
		assertEquals(0, MODEL.count(Task.EXTRACT) + MODEL.count(Task.REPLY), "no separate extraction or reply request");
		assertTrue(t1.get("reply").asString().contains("How much do you have saved"));
		assertEquals("APPLIED", t1.get("extraction").get("status").asString());
		assertEquals(7, t1.get("extraction").get("changesApplied").asInt(), "four figures plus the objective, the decision type and the currency");
		assertEquals("NEEDS_INFORMATION", t1.get("understanding").get("readiness").asString());
		assertEquals("OPENING_BALANCE", t1.get("understanding").get("missingInformation").get(0).get("field").asString());
		assertEquals("FULL", t1.get("understanding").get("promptLayer").asString());

		JsonNode s1 = sheet(a, c);
		assertEquals("SAVINGS_GOAL", s1.get("decisionType").asString());
		assertEquals("EGP", s1.get("currencyCode").asString());
		assertEquals("Save 20,000 EGP within ten months", s1.get("objective").asString());
		assertKnown(fieldOf(s1, "SAVINGS_TARGET"), "20000");
		assertKnown(fieldOf(s1, "HORIZON_MONTHS"), "10");
		assertKnown(fieldOf(s1, "MONTHLY_INFLOW"), "15000");
		assertKnown(fieldOf(s1, "MONTHLY_OUTFLOW"), "9000");
		assertNotRecorded(fieldOf(s1, "OPENING_BALANCE"));
		assertEquals("NEEDS_INFORMATION", s1.get("readiness").get("status").asString());
		assertEquals(1, s1.get("readiness").get("missing").size());

		// H. Analyze now before the savings are known: refused with the missing input, nothing is run on a guess.
		MvcResult early = postRaw(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false}");
		assertEquals(422, early.getResponse().getStatus());
		JsonNode problem = read(early);
		assertEquals("ANALYSIS_INPUTS_MISSING", problem.get("code").asString());
		assertEquals("OPENING_BALANCE", problem.get("missing").get(0).get("key").asString());
		assertEquals(0, jdbc.queryForObject("select count(*) from analysis_runs where decision_input_id = ?::uuid", Integer.class, s1.get("id").asString()));

		// D. Second message: the prompt carries the authoritative record and the missing field; only the new fact is applied.
		MODEL.turnWith(b -> Reply.chat(secondAnswer()));
		JsonNode t2 = say(a, c, SECOND);
		String prompt2 = MODEL.seen(Task.TURN).get(1).system();
		assertTrue(prompt2.contains("\"latestMessage\":\"" + SECOND + "\""));
		assertTrue(prompt2.contains("\"field\":\"SAVINGS_TARGET\"") && prompt2.contains("20000"), "the record reaches the stateless model");
		assertTrue(prompt2.contains("\"missing\":[\"OPENING_BALANCE\"]"), "the outstanding field is named");
		assertTrue(prompt2.contains("How much do you have saved"), "the previous question is listed so it is not repeated blindly");
		assertFalse(prompt2.contains("## Reference"), "the second turn sends the compact core layer");
		assertEquals(1, t2.get("extraction").get("changesApplied").asInt(), "only the incremental change");
		assertEquals("READY", t2.get("understanding").get("readiness").asString());

		JsonNode s2 = sheet(a, c);
		assertKnown(fieldOf(s2, "OPENING_BALANCE"), "5000");
		assertKnown(fieldOf(s2, "SAVINGS_TARGET"), "20000");
		assertKnown(fieldOf(s2, "HORIZON_MONTHS"), "10");
		assertKnown(fieldOf(s2, "MONTHLY_INFLOW"), "15000");
		assertKnown(fieldOf(s2, "MONTHLY_OUTFLOW"), "9000");
		assertTrue(s2.get("readiness").get("ready").asBoolean());

		// H. Analyze now: the Java engine runs on the record, no model request is made for the figures.
		int before = LLM.chatRequests().size();
		String click = UUID.randomUUID().toString();
		JsonNode r1 = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false,\"clientRequestId\":\"" + click + "\"}");
		assertEquals(before, LLM.chatRequests().size(), "Analyze now re-reads nothing: the record is already validated");
		assertEquals("DECISION_INPUT", r1.get("planSource").asString());
		JsonNode goal = stepOf(r1, "evaluate_savings_goal");
		assertEquals("COMPLETED", goal.get("status").asString());
		JsonNode g = goal.get("data");
		assertEquals(d("6000.00"), g.get("monthlySurplus").decimalValue());
		assertEquals(d("15000.00"), g.get("remainingToSave").decimalValue());
		assertEquals(d("1500.00"), g.get("requiredMonthlySaving").decimalValue());
		assertEquals(d("65000.00"), g.get("projectedSavingsAtDeadline").decimalValue());
		assertEquals(3, g.get("monthsNeeded").asInt());
		assertTrue(g.get("feasible").asBoolean());
		assertEquals(s2.get("version").asLong(), r1.get("decisionInputVersion").asLong(), "the result names the exact record version it used");
		String snapshot = jdbc.queryForObject("select input_snapshot_json from analysis_runs where id = ?::uuid", String.class, r1.get("analysisId").asString());
		assertTrue(snapshot.contains("SAVINGS_TARGET") && snapshot.contains("5000"), "the exact input snapshot is stored with the result");

		// The same click delivered twice gives the same analysis, not a second one.
		JsonNode again = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false,\"clientRequestId\":\"" + click + "\"}");
		assertEquals(r1.get("analysisId").asString(), again.get("analysisId").asString());

		// E. Correction: the existing value is updated with history; the earlier analysis is now outdated.
		MODEL.turnWith(b -> Reply.chat(turnAnswer("Updated: your monthly expenses are now 10,000 EGP.", null, null, "EGP",
				sheetField("MONTHLY_OUTFLOW", "10000", "MONTH", true, "actually 10,000 EGP, not 9,000"))));
		JsonNode t3 = say(a, c, "My monthly expenses are actually 10,000 EGP, not 9,000 EGP.");
		assertEquals(1, t3.get("extraction").get("changesApplied").asInt());
		assertEquals(0, t3.get("extraction").get("conflictsOpened").asInt());
		assertKnown(fieldOf(sheet(a, c), "MONTHLY_OUTFLOW"), "10000");
		boolean changeLogged = false;
		for (JsonNode e : getOk(a, path(c, "/decision-input/history"))) {
			if ("MONTHLY_OUTFLOW".equals(e.get("fieldKey").asString()) && "CHANGE".equals(e.get("action").asString())) {
				changeLogged = e.get("oldText").asString().contains("9000") && e.get("newText").asString().contains("10000");
			}
		}
		assertTrue(changeLogged, "the correction is traceable");
		JsonNode old = getOk(a, "/api/v1/agent/analyses/" + r1.get("analysisId").asString());
		assertTrue(old.get("stale").asBoolean(), "an earlier result is never presented as current");

		// Reanalysis uses the latest record and is a new analysis.
		JsonNode r2 = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":false,\"clientRequestId\":\"" + UUID.randomUUID() + "\"}");
		assertNotEquals(r1.get("analysisId").asString(), r2.get("analysisId").asString());
		assertEquals(d("5000.00"), stepOf(r2, "evaluate_savings_goal").get("data").get("monthlySurplus").decimalValue());
		assertFalse(getOk(a, "/api/v1/agent/analyses/" + r2.get("analysisId").asString()).get("stale").asBoolean());

		// G. A different figure without a correction is held as a conflict, the recorded value stays.
		MODEL.turnWith(b -> Reply.chat(turnAnswer("You said 15,000 EGP before. Which income is right?", null, null, "EGP",
				sheetField("MONTHLY_INFLOW", "12000", "MONTH", false, "monthly income is 12,000 EGP"))));
		JsonNode t4 = say(a, c, "My monthly income is 12,000 EGP.");
		assertEquals(1, t4.get("extraction").get("conflictsOpened").asInt());
		JsonNode s4 = sheet(a, c);
		assertKnown(fieldOf(s4, "MONTHLY_INFLOW"), "15000");
		assertEquals("MONTHLY_INFLOW", s4.get("conflicts").get(0).get("fieldKey").asString());
	}

	@Test
	void an_amount_without_a_period_is_not_assumed_monthly() throws Exception {
		Account a = newAccount("period");
		String c = conversation(a, null);
		MODEL.turnWith(b -> Reply.chat(turnAnswer("Is the 15,000 per month, per week or per year?", null, null, null,
				sheetField("MONTHLY_INFLOW", "15000", null, false, "I earn 15,000"))));

		JsonNode t = say(a, c, "I earn 15,000.");

		assertEquals(0, t.get("extraction").get("changesApplied").asInt());
		assertTrue(t.get("extraction").get("rejected").toString().contains("No time period"), t.get("extraction").toString());
		assertNotRecorded(fieldOf(sheet(a, c), "MONTHLY_INFLOW"));
	}

	@Test
	void a_number_the_user_never_wrote_is_refused_even_inside_a_valid_turn() throws Exception {
		Account a = newAccount("invent");
		String c = conversation(a, null);
		MODEL.turnWith(b -> Reply.chat(turnAnswer("Noted.", null, null, null, sheetField("OPENING_BALANCE", "0", null, false, "assumed"))));

		JsonNode t = say(a, c, "I want to save some money.");

		assertEquals(0, t.get("extraction").get("changesApplied").asInt(), "an unknown is never turned into 0");
		assertNotRecorded(fieldOf(sheet(a, c), "OPENING_BALANCE"));
	}

	/* ===================== I. long-running answers ===================== */

	@Test
	void a_slow_answer_is_a_background_task_that_survives_the_request_and_is_never_duplicated() throws Exception {
		Account a = newAccount("slow");
		String c = conversation(a, null);
		MODEL.turnWith(b -> Reply.delayed(Reply.chat(firstAnswer()), 1500));
		String requestId = UUID.randomUUID().toString();
		String body = "{\"message\":" + json.writeValueAsString(FIRST) + ",\"clientRequestId\":\"" + requestId + "\"}";

		// The browser does not wait: 202 with the task id while the model is still working.
		MvcResult accepted = postRaw(a, path(c, "/messages?wait=0"), body);
		assertEquals(202, accepted.getResponse().getStatus());
		JsonNode pending = read(accepted);
		String taskId = pending.get("taskId").asString();
		assertTrue(List.of("PENDING", "PROCESSING").contains(pending.get("taskStatus").asString()));

		// The same message sent again (a retry after a dropped connection) is the same task: no second message.
		MvcResult duplicate = postRaw(a, path(c, "/messages?wait=0"), body);
		assertEquals(taskId, read(duplicate).get("taskId").asString());
		// A different message while the answer is still running is refused, so answers stay in order.
		MvcResult other = postRaw(a, path(c, "/messages?wait=0"), "{\"message\":\"another one\"}");
		assertEquals(409, other.getResponse().getStatus());
		assertEquals("AGENT_TASK_IN_PROGRESS", read(other).get("code").asString());
		String activeStatus = getOk(a, path(c, "")).get("activeTask").get("status").asString();
		assertTrue(List.of("PENDING", "PROCESSING").contains(activeStatus), "a revisited conversation shows the running task: " + activeStatus);

		// Nobody polls for a while (the browser was closed); the task finishes on its own and is there afterwards.
		Thread.sleep(2500);
		JsonNode done = awaitTask(a, taskId);
		assertEquals("COMPLETED", done.get("status").asString());
		assertTrue(done.get("turn").get("reply").asString().contains("How much do you have saved"));
		JsonNode detail = getOk(a, path(c, ""));
		assertEquals(2, detail.get("messages").size(), "one user message, one answer");
		assertTrue(detail.get("activeTask").isNull() || detail.get("activeTask").isMissingNode());
		assertEquals(1, MODEL.count(Task.TURN));
		assertKnown(fieldOf(sheet(a, c), "SAVINGS_TARGET"), "20000");
	}

	@Test
	void a_task_delivered_twice_or_processed_by_two_workers_is_applied_exactly_once() throws Exception {
		Account a = newAccount("twice");
		String c = conversation(a, null);
		MODEL.turnWith(b -> Reply.delayed(Reply.chat(firstAnswer()), 800));
		String taskId = read(postRaw(a, path(c, "/messages?wait=0"), "{\"message\":" + json.writeValueAsString(FIRST) + "}")).get("taskId").asString();

		// Two more deliveries of the same task while the first worker holds it, and one after it completed.
		List<CompletableFuture<Void>> extra = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			extra.add(CompletableFuture.runAsync(() -> processor.process(UUID.fromString(taskId))));
		}
		extra.forEach(CompletableFuture::join);
		JsonNode done = awaitTask(a, taskId);
		processor.process(UUID.fromString(taskId));

		assertEquals("COMPLETED", done.get("status").asString());
		assertEquals(1, MODEL.count(Task.TURN), "one model request, whatever the number of deliveries");
		assertEquals(2, getOk(a, path(c, "")).get("messages").size());
		assertEquals(4, countEvents(c), "the four facts are recorded once each");
	}

	private int countEvents(String c) {
		return jdbc.queryForObject("select count(*) from decision_input_events e join decision_inputs d on d.id = e.decision_input_id "
				+ "where d.conversation_id = ?::uuid and e.field_key in ('SAVINGS_TARGET','HORIZON_MONTHS','MONTHLY_INFLOW','MONTHLY_OUTFLOW')", Integer.class, c);
	}

	@Test
	void a_task_left_processing_by_a_previous_server_run_is_restarted_after_a_restart() throws Exception {
		Account a = newAccount("restart");
		String c = conversation(a, null);
		insertMessage(c, "USER", FIRST);
		String messageId = jdbc.queryForObject("select id::text from agent_messages where conversation_id = ?::uuid", String.class, c);
		// What a crash leaves behind: a task claimed before this server started, with a lease that has not run out yet.
		String taskId = jdbc.queryForObject("insert into agent_tasks (owner_user_id, conversation_id, user_message_id, status, attempts, prompt_version, "
				+ "started_at, lease_until) select owner_user_id, id, ?::uuid, 'PROCESSING', 1, '3.0.0', now() - interval '1 day', now() + interval '1 hour' "
				+ "from agent_conversations where id = ?::uuid returning id::text", String.class, messageId, c);
		MODEL.turnWith(b -> Reply.chat(firstAnswer()));

		tasks.recoverAfterRestart();

		JsonNode done = awaitTask(a, taskId);
		assertEquals("COMPLETED", done.get("status").asString());
		assertEquals(2, done.get("attempts").asInt());
		assertKnown(fieldOf(sheet(a, c), "MONTHLY_INFLOW"), "15000");
	}

	/* ===================== J. failures ===================== */

	@Test
	void a_failed_explanation_never_invalidates_the_verified_simulation() throws Exception {
		Account a = newAccount("explainfail");
		String c = conversation(a, null);
		MODEL.turnWith(b -> Reply.chat(firstAnswer()));
		say(a, c, FIRST);
		MODEL.turnWith(b -> Reply.chat(secondAnswer()));
		say(a, c, SECOND);
		MODEL.explainWith(b -> Reply.error(503, "high demand"));

		JsonNode r = postOk(a, "/api/v1/agent/analyze", "{\"conversationId\":\"" + c + "\",\"useAi\":true}");

		assertEquals("DETERMINISTIC", r.get("narrative").get("source").asString(), "the fixed explanation is used instead");
		assertEquals("COMPLETED", stepOf(r, "evaluate_savings_goal").get("status").asString());
		assertEquals(d("1500.00"), stepOf(r, "evaluate_savings_goal").get("data").get("requiredMonthlySaving").decimalValue());
		assertTrue(r.get("narrative").get("content").get("keyFindings").toString().contains("1500.00"), "the deterministic text quotes the engine figures");
		assertEquals(0, MODEL.count(Task.EXTRACT), "nothing needed re-reading before the analysis");
	}

	@Test
	void a_greeting_records_nothing_and_still_gets_an_answer() throws Exception {
		Account a = newAccount("hello");
		String c = conversation(a, null);
		MODEL.reply("Hello! Tell me about the decision you are thinking about.");
		MODEL.extract(NOTHING);

		JsonNode t = say(a, c, "Hi");

		assertEquals("NO_CHANGE", t.get("extraction").get("status").asString());
		assertEquals("NOTHING_RECORDED", sheet(a, c).get("readiness").get("status").asString());
		assertEquals(extraction(), NOTHING);
	}
}
