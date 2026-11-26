package com.novaris.lifesimulator;

import static com.novaris.lifesimulator.testsupport.ScriptedModel.NOTHING;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.change;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.extraction;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.setItem;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.setSheet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;

/**
 * The Decision Input System through its API: manual edits with provenance, optimistic locking (an out-of-date edit is
 * refused, never merged), simultaneous edits, the explicit states unknown / not applicable / not recorded, bounds, items,
 * history and what the sheet says it can calculate. No AI request is made except where a chat message is part of the case.
 */
class DecisionInputIntegrationTests extends AgentIntegrationTestBase {

	private String url(String conversation, String tail) {
		return "/api/v1/agent/conversations/" + conversation + "/decision-input" + tail;
	}

	private static String edit(String field, String action, String number, String certainty) {
		return "{\"field\":\"" + field + "\",\"action\":\"" + action + "\"" + (number == null ? "" : ",\"number\":" + number)
				+ (certainty == null ? "" : ",\"certainty\":\"" + certainty + "\"") + "}";
	}

	private JsonNode update(Account a, String c, long version, String partsJson) throws Exception {
		return putOk(a, url(c, ""), "{\"expectedVersion\":" + version + "," + partsJson + "}");
	}

	private MvcResult updateRaw(Account a, String c, long version, String partsJson) throws Exception {
		return putRaw(a, url(c, ""), "{\"expectedVersion\":" + version + "," + partsJson + "}");
	}

	private static long versionOf(JsonNode sheet) {
		return sheet.get("version").asLong();
	}

	/* ---------- a new sheet ---------- */

	@Test
	void a_new_conversation_starts_with_an_empty_sheet_where_nothing_is_a_number() throws Exception {
		Account a = newAccount("fresh");
		String c = conversation(a, null);

		JsonNode s = sheet(a, c);

		assertEquals(0, versionOf(s));
		assertTrue(s.get("objective").isNull());
		assertEquals(0, s.get("items").size());
		assertEquals(0, s.get("conflicts").size());
		for (JsonNode f : s.get("fields")) {
			assertNotRecorded(f);
		}
		assertEquals(7, s.get("fields").size(), "six planning figures and the amount of a savings goal");
		assertFalse(s.get("canAnalyze").asBoolean(), "nothing is recorded, so nothing can be calculated yet");
		assertEquals(0, s.get("sync").get("pending").asInt());
		assertEquals(9, s.get("decisionTypes").size(), "eight general types and SAVINGS_GOAL");
	}

	@Test
	void two_conversations_keep_independent_decision_inputs() throws Exception {
		Account a = newAccount("twoconv");
		String first = conversation(a, null);
		String second = conversation(a, null);

		update(a, first, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "SET", "3000", null) + "]");

		assertKnown(fieldOf(sheet(a, first), "MONTHLY_INFLOW"), "3000");
		assertNotRecorded(fieldOf(sheet(a, second), "MONTHLY_INFLOW"));
	}

	/* ---------- manual edits ---------- */

	@Test
	void a_manual_edit_records_the_person_as_the_source_and_moves_the_version_on() throws Exception {
		Account a = newAccount("manual");
		String c = conversation(a, null);

		JsonNode s = update(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "SET", "3000", "ESTIMATE") + "]");

		JsonNode f = fieldOf(s, "MONTHLY_INFLOW");
		assertKnown(f, "3000");
		assertEquals("MANUAL", f.get("source").asString());
		assertEquals("ESTIMATE", f.get("certainty").asString());
		assertEquals(1, versionOf(s));
		assertEquals(1, f.get("writtenVersion").asLong());
		JsonNode history = getOk(a, url(c, "/history"));
		assertEquals(1, history.size());
		assertEquals("SET", history.get(0).get("action").asString());
		assertEquals("MANUAL", history.get(0).get("source").asString());
		assertEquals("MONTHLY_INFLOW", history.get(0).get("fieldKey").asString());
	}

	@Test
	void an_edit_based_on_an_out_of_date_view_is_refused_and_overwrites_nothing() throws Exception {
		Account a = newAccount("stale");
		String c = conversation(a, null);
		update(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "SET", "3000", null) + "]");

		MvcResult stale = updateRaw(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "SET", "9999", null) + "]");

		assertEquals(409, stale.getResponse().getStatus());
		assertEquals("DECISION_INPUT_STALE", read(stale).get("code").asString());
		JsonNode s = sheet(a, c);
		assertKnown(fieldOf(s, "MONTHLY_INFLOW"), "3000");
		assertEquals(1, versionOf(s), "a refused edit changes nothing, not even the version");
	}

	@Test
	void simultaneous_edits_of_the_same_version_let_exactly_one_win() throws Exception {
		Account a = newAccount("race");
		String c = conversation(a, null);
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < 4; i++) {
				String number = String.valueOf(1000 + i);
				results.add(pool.submit(() -> {
					go.await();
					return updateRaw(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "SET", number, null) + "]").getResponse().getStatus();
				}));
			}
			go.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> f : results) {
				statuses.add(f.get(30, TimeUnit.SECONDS));
			}
			assertEquals(1, statuses.stream().filter(s -> s == 200).count(), "exactly one edit wins: " + statuses);
			assertEquals(3, statuses.stream().filter(s -> s == 409).count(), "the others are told the sheet changed: " + statuses);
		}
		finally {
			pool.shutdownNow();
		}
		assertEquals(1, versionOf(sheet(a, c)));
		assertEquals(1, getOk(a, url(c, "/history")).size(), "one change was recorded, not four");
	}

	@Test
	void a_typed_zero_is_a_value_but_an_empty_box_is_never_saved_as_zero() throws Exception {
		Account a = newAccount("zeroform");
		String c = conversation(a, null);

		MvcResult empty = updateRaw(a, c, 0, "\"edits\":[" + edit("MONTHLY_OUTFLOW", "SET", null, null) + "]");
		assertEquals(400, empty.getResponse().getStatus());
		assertEquals("INVALID_DECISION_INPUT", read(empty).get("code").asString());
		assertNotRecorded(fieldOf(sheet(a, c), "MONTHLY_OUTFLOW"));
		assertEquals(0, versionOf(sheet(a, c)));

		JsonNode zero = update(a, c, 0, "\"edits\":[" + edit("MONTHLY_OUTFLOW", "SET", "0", null) + "]");
		assertKnown(fieldOf(zero, "MONTHLY_OUTFLOW"), "0");
	}

	@Test
	void unknown_not_applicable_and_cleared_are_three_different_states_and_none_of_them_is_a_number() throws Exception {
		Account a = newAccount("states");
		String c = conversation(a, null);
		JsonNode s = update(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "MARK_UNKNOWN", null, null) + "," + edit("RESERVE_TARGET", "MARK_NOT_APPLICABLE", null, null)
				+ "," + edit("MONTHLY_OUTFLOW", "SET", "1800", null) + "]");

		assertUnknown(fieldOf(s, "MONTHLY_INFLOW"));
		JsonNode notApplicable = fieldOf(s, "RESERVE_TARGET");
		assertEquals("NOT_APPLICABLE", notApplicable.get("state").asString());
		assertTrue(notApplicable.get("number").isNull());
		assertKnown(fieldOf(s, "MONTHLY_OUTFLOW"), "1800");

		JsonNode cleared = update(a, c, versionOf(s), "\"edits\":[" + edit("MONTHLY_OUTFLOW", "CLEAR", null, null) + "]");
		assertNotRecorded(fieldOf(cleared, "MONTHLY_OUTFLOW"));
		JsonNode history = getOk(a, url(c, "/history"));
		List<String> actions = new ArrayList<>();
		history.forEach(h -> actions.add(h.get("action").asString()));
		assertTrue(actions.containsAll(List.of("MARK_UNKNOWN", "MARK_NOT_APPLICABLE", "SET", "CLEAR")), actions.toString());
	}

	@Test
	void values_outside_their_bounds_are_refused_and_nothing_is_changed() throws Exception {
		Account a = newAccount("bounds");
		String c = conversation(a, null);
		String[][] bad = {
				{"WEEKLY_CAPACITY_HOURS", "500"}, // more hours than a week has
				{"WEEKLY_CAPACITY_HOURS", "-1"},
				{"MONTHLY_INFLOW", "-5"},
				{"MONTHLY_OUTFLOW", "1000000000000000"},
				{"HORIZON_MONTHS", "61"},
				{"HORIZON_MONTHS", "2.5"},
				{"HORIZON_MONTHS", "0"},
		};
		for (String[] b : bad) {
			MvcResult r = updateRaw(a, c, 0, "\"edits\":[" + edit(b[0], "SET", b[1], null) + "]");
			assertEquals(400, r.getResponse().getStatus(), b[0] + "=" + b[1]);
			assertEquals("INVALID_DECISION_INPUT", read(r).get("code").asString(), b[0] + "=" + b[1]);
		}
		MvcResult unknownField = updateRaw(a, c, 0, "\"edits\":[" + edit("NOT_A_FIELD", "SET", "1", null) + "]");
		assertEquals(400, unknownField.getResponse().getStatus());
		MvcResult unknownAction = updateRaw(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "EXPLODE", "1", null) + "]");
		assertEquals(400, unknownAction.getResponse().getStatus());
		assertEquals(0, versionOf(sheet(a, c)));
		for (JsonNode f : sheet(a, c).get("fields")) {
			assertNotRecorded(f);
		}
		assertKnown(fieldOf(update(a, c, 0, "\"edits\":[" + edit("HORIZON_MONTHS", "SET", "12", null) + "]"), "HORIZON_MONTHS"), "12");
	}

	@Test
	void the_objective_and_the_kind_of_decision_can_be_set_and_cleared_by_hand() throws Exception {
		Account a = newAccount("objform");
		String c = conversation(a, null);

		JsonNode s = update(a, c, 0, "\"objective\":\"Should I take the weekend job?\",\"decisionType\":\"JOB_CHANGE\"");

		assertEquals("Should I take the weekend job?", s.get("objective").asString());
		assertEquals("MANUAL", s.get("objectiveSource").asString());
		assertEquals("JOB_CHANGE", s.get("decisionType").asString());

		JsonNode cleared = update(a, c, versionOf(s), "\"clearObjective\":true");
		assertTrue(cleared.get("objective").isNull());
		MvcResult badType = updateRaw(a, c, versionOf(cleared), "\"decisionType\":\"WORLD_DOMINATION\"");
		assertEquals(400, badType.getResponse().getStatus());
	}

	/* ---------- items ---------- */

	@Test
	void items_are_added_edited_and_removed_by_hand_with_their_own_bounds() throws Exception {
		Account a = newAccount("items");
		String c = conversation(a, null);

		JsonNode added = update(a, c, 0, "\"addItems\":[{\"kind\":\"RISK\",\"name\":\"Layoff\"},{\"kind\":\"OBJECTIVE\",\"name\":\"Finish thesis\"}]");
		JsonNode risk = itemOf(added, "RISK", "Layoff");
		assertNotNull(risk);
		for (JsonNode f : risk.get("fields")) {
			assertNotRecorded(f);
		}
		String riskId = risk.get("id").asString();

		JsonNode edited = update(a, c, versionOf(added), "\"edits\":[{\"itemId\":\"" + riskId + "\",\"field\":\"PROBABILITY\",\"action\":\"SET\",\"number\":0.2}]");
		assertKnown(fieldOfItem(itemOf(edited, "RISK", "Layoff"), "PROBABILITY"), "0.2");

		MvcResult tooHigh = updateRaw(a, c, versionOf(edited), "\"edits\":[{\"itemId\":\"" + riskId + "\",\"field\":\"PROBABILITY\",\"action\":\"SET\",\"number\":1.5}]");
		assertEquals(400, tooHigh.getResponse().getStatus());
		MvcResult wrongField = updateRaw(a, c, versionOf(edited), "\"edits\":[{\"itemId\":\"" + riskId + "\",\"field\":\"HOURS_PER_WEEK\",\"action\":\"SET\",\"number\":3}]");
		assertEquals(400, wrongField.getResponse().getStatus(), "a risk has no weekly hours");

		JsonNode again = update(a, c, versionOf(edited), "\"addItems\":[{\"kind\":\"RISK\",\"name\":\"layoff\"}]");
		assertEquals(2, again.get("items").size(), "the same name is the same item, not a second one");
		assertEquals(versionOf(edited), versionOf(again), "adding something that exists changes nothing");

		JsonNode removed = update(a, c, versionOf(again), "\"removeItems\":[\"" + riskId + "\"]");
		assertNull(itemOf(removed, "RISK", "Layoff"));
		assertEquals(1, removed.get("items").size());
		List<String> actions = new ArrayList<>();
		getOk(a, url(c, "/history")).forEach(h -> actions.add(h.get("action").asString()));
		assertTrue(actions.containsAll(List.of("ITEM_ADDED", "ITEM_REMOVED", "SET")), actions.toString());
	}

	@Test
	void an_item_of_another_conversation_cannot_be_edited_through_this_one() throws Exception {
		Account a = newAccount("crossitem");
		String first = conversation(a, null);
		String second = conversation(a, null);
		JsonNode added = update(a, first, 0, "\"addItems\":[{\"kind\":\"RISK\",\"name\":\"Layoff\"}]");
		String riskId = itemOf(added, "RISK", "Layoff").get("id").asString();

		MvcResult r = updateRaw(a, second, 0, "\"edits\":[{\"itemId\":\"" + riskId + "\",\"field\":\"PROBABILITY\",\"action\":\"SET\",\"number\":0.5}]");

		assertEquals(400, r.getResponse().getStatus());
		assertNotRecorded(fieldOfItem(itemOf(sheet(a, first), "RISK", "Layoff"), "PROBABILITY"));
	}

	@Test
	void the_chat_cannot_remove_an_item_without_an_explicit_statement_but_can_when_the_user_says_so() throws Exception {
		Account a = newAccount("dropitem");
		String c = conversation(a, null);
		update(a, c, 0, "\"addItems\":[{\"kind\":\"COMMITMENT\",\"name\":\"Gym\"}]");

		MODEL.extract(extraction(change("COMMITMENT", "Gym", null, "REMOVE_ITEM", "null", null, "CONFIRMED", false, "")));
		JsonNode refused = say(a, c, "I go to the gym");
		assertEquals(1, refused.get("extraction").get("rejectedCount").asInt(), "the removal is refused: " + refused.get("extraction"));
		assertEquals(0, refused.get("extraction").get("changesApplied").asInt());
		assertNotNull(itemOf(sheet(a, c), "COMMITMENT", "Gym"));

		MODEL.extract(extraction(change("COMMITMENT", "Gym", null, "REMOVE_ITEM", "null", null, "CONFIRMED", true, "forget the gym")));
		say(a, c, "Forget the gym, I stopped going");
		assertNull(itemOf(sheet(a, c), "COMMITMENT", "Gym"));
	}

	/* ---------- what the sheet can calculate ---------- */

	@Test
	void the_sheet_says_what_can_and_cannot_be_calculated_from_what_is_recorded() throws Exception {
		Account a = newAccount("coverage");
		String c = conversation(a, null);

		JsonNode s = update(a, c, 0, "\"edits\":[" + edit("MONTHLY_INFLOW", "SET", "3200", null) + "]");

		assertTrue(s.get("canAnalyze").asBoolean());
		assertEquals("AVAILABLE", metric(s, "MONTHLY_INFLOW"));
		assertEquals("UNAVAILABLE", metric(s, "MONTHLY_OUTFLOW"));
		assertEquals("UNAVAILABLE", metric(s, "MONTHLY_BALANCE"), "income alone gives no balance");
		assertEquals("UNAVAILABLE", metric(s, "WEEKLY_TIME_BALANCE"));
		assertTrue(s.get("coverage").get("unknownInputs").toString().contains("Monthly"), s.get("coverage").toString());
		// Counts only: there is no percentage or score anywhere in the coverage.
		assertFalse(s.get("coverage").toString().toLowerCase().contains("confidence"));
		assertFalse(s.get("coverage").toString().toLowerCase().contains("percent"));
	}

	@Test
	void an_alternative_with_no_figures_is_listed_but_not_simulated() throws Exception {
		Account a = newAccount("altnote");
		String c = conversation(a, null);

		JsonNode s = update(a, c, 0, "\"addItems\":[{\"kind\":\"ALTERNATIVE\",\"name\":\"Stay\"}]");

		assertTrue(s.get("notes").toString().contains("No figures are recorded yet for: Stay"), s.get("notes").toString());
	}

	@Test
	void a_message_that_arrives_between_viewing_and_saving_makes_the_save_stale_not_lost() throws Exception {
		Account a = newAccount("viewsave");
		String c = conversation(a, null);
		long viewed = versionOf(sheet(a, c));
		MODEL.extract(extraction(setSheet("MONTHLY_INFLOW", "3200", "3200"), setItem("OBJECTIVE", "Thesis", "HOURS_PER_WEEK", "10", "10 hours")));
		say(a, c, "I earn 3200 a month and the thesis takes 10 hours a week");
		MODEL.extract(NOTHING);

		MvcResult r = updateRaw(a, c, viewed, "\"edits\":[" + edit("MONTHLY_OUTFLOW", "SET", "1800", null) + "]");

		assertEquals(409, r.getResponse().getStatus());
		assertEquals("DECISION_INPUT_STALE", read(r).get("code").asString());
		JsonNode current = sheet(a, c);
		assertKnown(fieldOf(current, "MONTHLY_INFLOW"), "3200");
		assertNotRecorded(fieldOf(current, "MONTHLY_OUTFLOW"));
		// Redoing the edit against the current version works.
		assertKnown(fieldOf(update(a, c, versionOf(current), "\"edits\":[" + edit("MONTHLY_OUTFLOW", "SET", "1800", null) + "]"), "MONTHLY_OUTFLOW"), "1800");
	}

	private static String metric(JsonNode sheet, String key) {
		for (JsonNode m : sheet.get("coverage").get("metrics")) {
			if (key.equals(m.get("key").asString())) {
				return m.get("status").asString();
			}
		}
		throw new AssertionError("no metric " + key);
	}
}
