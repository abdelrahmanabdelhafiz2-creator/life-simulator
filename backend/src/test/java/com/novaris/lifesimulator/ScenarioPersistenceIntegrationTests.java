package com.novaris.lifesimulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.novaris.lifesimulator.testsupport.TestAccounts;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Database-backed tests for saving what-if scenarios. They cover the all-or-nothing contract of
 * {@code POST/PUT /api/v1/scenarios} (name and values change together), duplicate-name reporting, user isolation
 * and the {@code updatedAt} timestamp. Each test registers its own accounts and deletes them afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ScenarioPersistenceIntegrationTests {

	private static final String SCENARIOS = "/api/v1/scenarios";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ObjectMapper json;

	private final List<Account> accounts = new ArrayList<>();
	private Account owner;

	@BeforeEach
	void register() throws Exception {
		owner = newAccount();
	}

	@AfterEach
	void cleanUp() throws Exception {
		for (Account account : accounts) {
			TestAccounts.delete(mvc, account);
		}
		accounts.clear();
	}

	private Account newAccount() throws Exception {
		Account account = TestAccounts.registerAndLogin(mvc, "scenario");
		accounts.add(account);
		return account;
	}

	private ResultActions save(Account as, String method, String path, String body) throws Exception {
		var request = method.equals("PUT") ? put(path) : post(path);
		return mvc.perform(request.with(csrf()).session(as.session()).contentType("application/json").content(body));
	}

	private JsonNode body(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	/** Numeric values compared by value, not by text: JSON "8.00" and 8.0 are the same number. */
	private static String norm(String number) {
		return new BigDecimal(number).stripTrailingZeros().toPlainString();
	}

	private Map<String, String> values(JsonNode scenario) {
		Map<String, String> out = new TreeMap<>();
		for (JsonNode m : scenario.get("modifications")) {
			out.put(m.get("fieldName").asText(), norm(m.get("newValue").asText()));
		}
		return out;
	}

	/** Expected values as {@code field, number, field, number, ...}. */
	private static Map<String, String> expect(String... fieldAndValue) {
		Map<String, String> out = new TreeMap<>();
		for (int i = 0; i < fieldAndValue.length; i += 2) {
			out.put(fieldAndValue[i], norm(fieldAndValue[i + 1]));
		}
		return out;
	}

	private JsonNode fetch(Account as, String id) throws Exception {
		return body(mvc.perform(get(SCENARIOS + "/" + id).session(as.session())).andExpect(status().isOk()));
	}

	private int scenarioCount(Account as) throws Exception {
		return body(mvc.perform(get(SCENARIOS).session(as.session())).andExpect(status().isOk())).size();
	}

	@Test
	void create_stores_the_name_and_all_values_in_one_request() throws Exception {
		JsonNode created = body(save(owner, "POST", SCENARIOS, """
				{"name":"Part-time job","modifications":{"MONTHLY_INCOME":1200.10,"AVAILABLE_WEEKLY_HOURS":22.5}}
				""").andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("Part-time job")));

		assertEquals(expect("AVAILABLE_WEEKLY_HOURS", "22.50", "MONTHLY_INCOME", "1200.10"), values(created));
		assertEquals(values(created), values(fetch(owner, created.get("id").asText())), "what is stored equals what was returned");
	}

	@Test
	void create_without_modifications_still_works_for_name_only_clients() throws Exception {
		JsonNode created = body(save(owner, "POST", SCENARIOS, "{\"name\":\"Just a name\"}")
				.andExpect(status().isCreated()));
		assertTrue(values(created).isEmpty());
	}

	@Test
	void a_rejected_value_on_create_leaves_no_scenario_behind() throws Exception {
		// This is the former partial-failure case: the name was saved first, then a later value was rejected.
		save(owner, "POST", SCENARIOS, """
				{"name":"Too many hours","modifications":{"MONTHLY_INCOME":500,"AVAILABLE_WEEKLY_HOURS":200}}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_SCENARIO_VALUE"));

		assertEquals(0, scenarioCount(owner), "nothing may be persisted when any value is rejected");

		// The user can fix the value and save again under the same name (no orphan blocks the retry).
		save(owner, "POST", SCENARIOS, """
				{"name":"Too many hours","modifications":{"MONTHLY_INCOME":500,"AVAILABLE_WEEKLY_HOURS":20}}
				""").andExpect(status().isCreated());
		assertEquals(1, scenarioCount(owner));
	}

	@Test
	void an_unknown_field_on_create_is_rejected_without_persisting_anything() throws Exception {
		save(owner, "POST", SCENARIOS, """
				{"name":"Bad field","modifications":{"MONTHLY_INCOME":500,"FAVOURITE_COLOUR":1}}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_SCENARIO_FIELD"));
		assertEquals(0, scenarioCount(owner));
	}

	@Test
	void duplicate_names_are_reported_as_scenario_name_taken_for_create_and_rename() throws Exception {
		save(owner, "POST", SCENARIOS, "{\"name\":\"Plan A\"}").andExpect(status().isCreated());

		save(owner, "POST", SCENARIOS, "{\"name\":\"Plan A\"}")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SCENARIO_NAME_TAKEN"));
		save(owner, "POST", SCENARIOS, "{\"name\":\"  Plan A  \"}")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SCENARIO_NAME_TAKEN"));

		String planB = body(save(owner, "POST", SCENARIOS, "{\"name\":\"Plan B\"}").andExpect(status().isCreated())).get("id").asText();
		save(owner, "PUT", SCENARIOS + "/" + planB, "{\"name\":\"Plan A\"}")
				.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SCENARIO_NAME_TAKEN"));
		assertEquals("Plan B", fetch(owner, planB).get("name").asText(), "a failed rename changes nothing");
		// Saving a scenario under its own current name is not a conflict.
		save(owner, "PUT", SCENARIOS + "/" + planB, "{\"name\":\"Plan B\"}").andExpect(status().isOk());
	}

	@Test
	void the_same_name_may_be_used_by_different_users() throws Exception {
		Account other = newAccount();
		save(owner, "POST", SCENARIOS, "{\"name\":\"Shared name\"}").andExpect(status().isCreated());
		save(other, "POST", SCENARIOS, "{\"name\":\"Shared name\"}").andExpect(status().isCreated());
	}

	@Test
	void put_with_modifications_replaces_the_stored_set() throws Exception {
		String id = body(save(owner, "POST", SCENARIOS, """
				{"name":"Replace me","modifications":{"MONTHLY_INCOME":1000,"MONTHLY_EXPENSES":400,"SAVINGS_TARGET":100}}
				""").andExpect(status().isCreated())).get("id").asText();

		JsonNode updated = body(save(owner, "PUT", SCENARIOS + "/" + id, """
				{"name":"Replaced","modifications":{"MONTHLY_INCOME":1500.55,"REQUIRED_GOAL_HOURS":8}}
				""").andExpect(status().isOk()));

		Map<String, String> expected = expect("MONTHLY_INCOME", "1500.55", "REQUIRED_GOAL_HOURS", "8.00");
		assertEquals("Replaced", updated.get("name").asText());
		assertEquals(expected, values(updated), "response shows the replaced set (expenses and savings target removed)");
		JsonNode stored = fetch(owner, id);
		assertEquals("Replaced", stored.get("name").asText());
		assertEquals(expected, values(stored));
	}

	@Test
	void put_without_modifications_keeps_the_values_and_an_empty_object_clears_them() throws Exception {
		String id = body(save(owner, "POST", SCENARIOS, """
				{"name":"Keep","modifications":{"MONTHLY_INCOME":1000}}
				""").andExpect(status().isCreated())).get("id").asText();

		JsonNode renamed = body(save(owner, "PUT", SCENARIOS + "/" + id, "{\"name\":\"Kept\"}").andExpect(status().isOk()));
		assertEquals(expect("MONTHLY_INCOME", "1000.00"), values(renamed));

		JsonNode cleared = body(save(owner, "PUT", SCENARIOS + "/" + id, "{\"name\":\"Kept\",\"modifications\":{}}").andExpect(status().isOk()));
		assertTrue(values(cleared).isEmpty());
		assertTrue(values(fetch(owner, id)).isEmpty());
	}

	@Test
	void a_rejected_value_on_update_leaves_name_and_values_exactly_as_before() throws Exception {
		String id = body(save(owner, "POST", SCENARIOS, """
				{"name":"Stable","modifications":{"MONTHLY_INCOME":1000,"SAVINGS_TARGET":200}}
				""").andExpect(status().isCreated())).get("id").asText();

		save(owner, "PUT", SCENARIOS + "/" + id, """
				{"name":"Renamed","modifications":{"MONTHLY_INCOME":2000,"AVAILABLE_WEEKLY_HOURS":999}}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_SCENARIO_VALUE"));

		JsonNode stored = fetch(owner, id);
		assertEquals("Stable", stored.get("name").asText(), "rename must not be applied when a value is rejected");
		assertEquals(expect("MONTHLY_INCOME", "1000.00", "SAVINGS_TARGET", "200.00"), values(stored));
	}

	@Test
	void changing_only_the_values_refreshes_updated_at() throws Exception {
		JsonNode created = body(save(owner, "POST", SCENARIOS, "{\"name\":\"Clock\",\"modifications\":{\"MONTHLY_INCOME\":1}}")
				.andExpect(status().isCreated()));
		String id = created.get("id").asText();
		Instant before = Instant.parse(fetch(owner, id).get("updatedAt").asText());
		Thread.sleep(20);

		save(owner, "PUT", SCENARIOS + "/" + id, "{\"name\":\"Clock\",\"modifications\":{\"MONTHLY_INCOME\":2}}")
				.andExpect(status().isOk());

		Instant after = Instant.parse(fetch(owner, id).get("updatedAt").asText());
		assertTrue(after.isAfter(before), "updatedAt must move when only the values change: " + before + " -> " + after);
	}

	@Test
	void another_user_can_neither_read_overwrite_nor_delete_a_scenario() throws Exception {
		String id = body(save(owner, "POST", SCENARIOS, """
				{"name":"Private","modifications":{"MONTHLY_INCOME":1000}}
				""").andExpect(status().isCreated())).get("id").asText();
		Account intruder = newAccount();

		mvc.perform(get(SCENARIOS + "/" + id).session(intruder.session())).andExpect(status().isNotFound());
		save(intruder, "PUT", SCENARIOS + "/" + id, "{\"name\":\"Hacked\",\"modifications\":{}}").andExpect(status().isNotFound());
		save(intruder, "POST", SCENARIOS + "/" + id + "/modifications", "{\"fieldName\":\"MONTHLY_INCOME\",\"newValue\":1}")
				.andExpect(status().isNotFound());
		mvc.perform(delete(SCENARIOS + "/" + id + "/modifications/MONTHLY_INCOME").with(csrf()).session(intruder.session()))
				.andExpect(status().isNotFound());
		mvc.perform(delete(SCENARIOS + "/" + id).with(csrf()).session(intruder.session())).andExpect(status().isNotFound());

		JsonNode stored = fetch(owner, id);
		assertEquals("Private", stored.get("name").asText());
		assertEquals(expect("MONTHLY_INCOME", "1000.00"), values(stored));
		assertEquals(0, scenarioCount(intruder));
	}

	@Test
	void the_saved_scenario_evaluates_the_same_as_the_equivalent_unsaved_request() throws Exception {
		// Backend consistency: GET /{id}/evaluate and POST /evaluate share one calculation path.
		String id = body(save(owner, "POST", SCENARIOS, """
				{"name":"Compare","modifications":{"MONTHLY_INCOME":2599.99,"MONTHLY_EXPENSES":100.10,"SAVINGS_TARGET":500.10}}
				""").andExpect(status().isCreated())).get("id").asText();

		JsonNode saved = body(mvc.perform(get(SCENARIOS + "/" + id + "/evaluate").session(owner.session()))
				.andExpect(status().isOk()));
		JsonNode adHoc = body(save(owner, "POST", SCENARIOS + "/evaluate", """
				{"modifications":{"MONTHLY_INCOME":2599.99,"MONTHLY_EXPENSES":100.10,"SAVINGS_TARGET":500.10}}
				""").andExpect(status().isOk()));

		assertEquals(adHoc.get("scenario"), saved.get("scenario"));
		assertEquals(adHoc.get("baseline"), saved.get("baseline"));
		assertEquals(adHoc.get("deltas"), saved.get("deltas"));
		assertEquals("2599.99", saved.get("scenario").get("monthlyIncome").decimalValue().toPlainString());
	}

	@Test
	void single_value_endpoints_still_work_and_keep_the_scenario_consistent() throws Exception {
		String id = body(save(owner, "POST", SCENARIOS, "{\"name\":\"Granular\"}").andExpect(status().isCreated())).get("id").asText();

		save(owner, "POST", SCENARIOS + "/" + id + "/modifications", "{\"fieldName\":\"MONTHLY_INCOME\",\"newValue\":10.5}")
				.andExpect(status().isCreated());
		save(owner, "POST", SCENARIOS + "/" + id + "/modifications", "{\"fieldName\":\"MONTHLY_INCOME\",\"newValue\":11.25}")
				.andExpect(status().isCreated());
		assertEquals(expect("MONTHLY_INCOME", "11.25"), values(fetch(owner, id)));

		mvc.perform(delete(SCENARIOS + "/" + id + "/modifications/MONTHLY_INCOME").with(csrf()).session(owner.session()))
				.andExpect(status().isNoContent());
		mvc.perform(delete(SCENARIOS + "/" + id + "/modifications/MONTHLY_INCOME").with(csrf()).session(owner.session()))
				.andExpect(status().isNoContent());
		assertTrue(values(fetch(owner, id)).isEmpty());
	}

	@Test
	void deleting_a_scenario_removes_its_values() throws Exception {
		String id = body(save(owner, "POST", SCENARIOS, """
				{"name":"Doomed","modifications":{"MONTHLY_INCOME":1,"MONTHLY_EXPENSES":2}}
				""").andExpect(status().isCreated())).get("id").asText();
		mvc.perform(delete(SCENARIOS + "/" + id).with(csrf()).session(owner.session())).andExpect(status().isNoContent());
		mvc.perform(get(SCENARIOS + "/" + id).session(owner.session())).andExpect(status().isNotFound());
		assertEquals(0, scenarioCount(owner));
	}
}
