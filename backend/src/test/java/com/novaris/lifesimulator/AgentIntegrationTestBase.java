package com.novaris.lifesimulator;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.testsupport.FakeLlmServer;
import com.novaris.lifesimulator.testsupport.ScriptedModel;
import com.novaris.lifesimulator.testsupport.TestAccounts;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Shared base of the database-backed Agent tests. The system AI provider is pointed at an embedded fake server that speaks
 * the LM Studio (OpenAI chat completions) wire format and is scripted by the test, so these tests run the real adapter,
 * gateway, parser, validator, engine and database against a <b>simulated</b> model. They say nothing about a real provider.
 * All subclasses share one Spring context (same properties).
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class AgentIntegrationTestBase {

	protected static final FakeLlmServer LLM = FakeLlmServer.start();
	protected static final ScriptedModel MODEL = new ScriptedModel();
	/** The e-mail that the test configuration lists as platform administrator. */
	protected static final String ADMIN_EMAIL = "admin-" + UUID.randomUUID() + "@example.test";
	private static final String SECRET_KEY = randomKey();

	@DynamicPropertySource
	static void agentProperties(DynamicPropertyRegistry registry) {
		registry.add("lifesimulator.ai.provider", () -> "lm-studio");
		registry.add("lifesimulator.ai.base-url", LLM::openAiBaseUrl);
		registry.add("lifesimulator.ai.model", () -> "fake-model");
		registry.add("lifesimulator.ai.api-key", () -> "");
		registry.add("lifesimulator.ai.gemini-api-key", () -> "");
		registry.add("lifesimulator.ai.admin-emails", () -> ADMIN_EMAIL);
		registry.add("lifesimulator.ai.secret-key", () -> SECRET_KEY);
		registry.add("lifesimulator.ai.retry-backoff-millis", () -> "0");
		registry.add("lifesimulator.ai.timeout-seconds", () -> "10");
	}

	@AfterAll
	static void noop() {
		// The fake server is shared by every subclass for the whole JVM and is closed with it.
	}

	@Autowired protected MockMvc mvc;
	@Autowired protected ObjectMapper json;
	@Autowired protected JdbcTemplate jdbc;

	private final List<Account> accounts = new ArrayList<>();

	@BeforeEach
	void resetModel() {
		LLM.reset();
		MODEL.clear();
		LLM.handler(MODEL::handle);
	}

	@AfterEach
	void deleteAccounts() throws Exception {
		for (Account a : accounts) {
			TestAccounts.delete(mvc, a);
		}
		accounts.clear();
	}

	protected Account newAccount(String prefix) throws Exception {
		Account a = TestAccounts.registerAndLogin(mvc, prefix);
		accounts.add(a);
		return a;
	}

	protected Account adminAccount() throws Exception {
		Account a = TestAccounts.registerAndLoginAs(mvc, ADMIN_EMAIL);
		accounts.add(a);
		return a;
	}

	private static String randomKey() {
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		return Base64.getEncoder().encodeToString(key);
	}

	/* ---------- request helpers ---------- */

	protected JsonNode postOk(Account as, String path, String body) throws Exception {
		return read(mvc.perform(post(path).with(csrf()).session(as.session()).contentType("application/json").content(body))
				.andExpect(status().is2xxSuccessful()).andReturn());
	}

	protected MvcResult postRaw(Account as, String path, String body) throws Exception {
		return mvc.perform(post(path).with(csrf()).session(as.session()).contentType("application/json").content(body)).andReturn();
	}

	protected JsonNode putOk(Account as, String path, String body) throws Exception {
		return read(mvc.perform(put(path).with(csrf()).session(as.session()).contentType("application/json").content(body))
				.andExpect(status().is2xxSuccessful()).andReturn());
	}

	protected MvcResult putRaw(Account as, String path, String body) throws Exception {
		return mvc.perform(put(path).with(csrf()).session(as.session()).contentType("application/json").content(body)).andReturn();
	}

	protected JsonNode getOk(Account as, String path) throws Exception {
		return read(mvc.perform(get(path).session(as.session())).andExpect(status().isOk()).andReturn());
	}

	protected MvcResult getRaw(Account as, String path) throws Exception {
		return mvc.perform(get(path).session(as.session())).andReturn();
	}

	protected MvcResult deleteRaw(Account as, String path) throws Exception {
		return mvc.perform(delete(path).with(csrf()).session(as.session())).andReturn();
	}

	/** Reads decimals exactly (scale kept), so "-5.00" in a response stays -5.00 and compares equal to an exact BigDecimal. */
	private static final tools.jackson.databind.json.JsonMapper EXACT = tools.jackson.databind.json.JsonMapper.builder()
			.enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

	protected JsonNode read(MvcResult result) throws Exception {
		String body = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
		return body.isBlank() ? json.createObjectNode() : EXACT.readTree(body);
	}

	protected String conversation(Account as, String entityId) throws Exception {
		String body = entityId == null ? "{}" : "{\"entityId\":\"" + entityId + "\"}";
		return postOk(as, "/api/v1/agent/conversations", body).get("id").asString();
	}

	protected JsonNode say(Account as, String conversationId, String message) throws Exception {
		return postOk(as, "/api/v1/agent/conversations/" + conversationId + "/messages", "{\"message\":" + json.writeValueAsString(message) + "}");
	}

	/** Polls a turn task until it is COMPLETED or FAILED (at most 20 s); the worker runs in the background. */
	protected JsonNode awaitTask(Account as, String taskId) throws Exception {
		long deadline = System.currentTimeMillis() + 20_000;
		JsonNode t = getOk(as, "/api/v1/agent/tasks/" + taskId);
		while (!"COMPLETED".equals(t.get("status").asString()) && !"FAILED".equals(t.get("status").asString()) && System.currentTimeMillis() < deadline) {
			Thread.sleep(50);
			t = getOk(as, "/api/v1/agent/tasks/" + taskId);
		}
		return t;
	}

	/* ---------- the decision input of a conversation ---------- */

	protected JsonNode sheet(Account as, String conversationId) throws Exception {
		return getOk(as, "/api/v1/agent/conversations/" + conversationId + "/decision-input");
	}

	/** A figure of the whole decision, by its key. */
	protected static JsonNode fieldOf(JsonNode sheet, String key) {
		for (JsonNode f : sheet.get("fields")) {
			if (key.equals(f.get("key").asString())) {
				return f;
			}
		}
		throw new AssertionError("The decision input has no field " + key);
	}

	/** An item (a goal, a commitment, a risk, an alternative), by kind and name; null when there is none. */
	protected static JsonNode itemOf(JsonNode sheet, String kind, String name) {
		for (JsonNode i : sheet.get("items")) {
			if (kind.equals(i.get("kind").asString()) && name.equalsIgnoreCase(i.get("name").asString())) {
				return i;
			}
		}
		return null;
	}

	protected static JsonNode fieldOfItem(JsonNode item, String key) {
		for (JsonNode f : item.get("fields")) {
			if (key.equals(f.get("key").asString())) {
				return f;
			}
		}
		throw new AssertionError("The item has no field " + key);
	}

	protected static void assertKnown(JsonNode field, String expected) {
		org.junit.jupiter.api.Assertions.assertEquals("KNOWN", field.get("state").asString(), field.toString());
		org.junit.jupiter.api.Assertions.assertEquals(0, new java.math.BigDecimal(expected).compareTo(field.get("number").decimalValue()),
				"expected " + expected + " in " + field);
	}

	/** Nothing recorded: the state says so and there is no figure at all (never a zero). */
	protected static void assertNotRecorded(JsonNode field) {
		org.junit.jupiter.api.Assertions.assertEquals("NOT_SUPPLIED", field.get("state").asString(), field.toString());
		org.junit.jupiter.api.Assertions.assertTrue(field.path("number").isNull() || field.path("number").isMissingNode(), field.toString());
	}

	protected static void assertUnknown(JsonNode field) {
		org.junit.jupiter.api.Assertions.assertEquals("UNKNOWN", field.get("state").asString(), field.toString());
		org.junit.jupiter.api.Assertions.assertTrue(field.path("number").isNull() || field.path("number").isMissingNode(), field.toString());
	}

	/**
	 * A proposed change that waits for confirmation, as older conversations stored them. The chat no longer produces these,
	 * but they stay decidable (confirm or reject) so nothing a user was shown is lost; this seeds one for those tests.
	 */
	protected String seedPendingOperation(String conversationId, String opType, String certainty, String payloadJson) {
		return jdbc.queryForObject("insert into agent_operations (owner_user_id, conversation_id, op_type, status, certainty, payload, summary, message) "
				+ "select owner_user_id, id, ?, 'PENDING_CONFIRMATION', ?, ?, 'Seeded older proposal', 'Waiting for your confirmation.' "
				+ "from agent_conversations where id = ?::uuid returning id::text", String.class, opType, certainty, payloadJson, conversationId);
	}

	/** A message that was stored without going through the chat (long histories, tests of the reply window). */
	protected void insertMessage(String conversationId, String role, String content) {
		jdbc.update("insert into agent_messages (conversation_id, owner_user_id, role, content) "
				+ "select id, owner_user_id, ?, ? from agent_conversations where id = ?::uuid", role, content, conversationId);
	}

	protected String createGoal(Account as, String title, String targetDate, String hours, String budget) throws Exception {
		return postOk(as, "/api/v1/goals", """
				{"title":"%s","description":"","category":"Test","priority":"MEDIUM","targetDate":"%s","requiredWeeklyHours":%s,"estimatedBudget":%s,"status":"PLANNING","progressPercent":0}
				""".formatted(title, targetDate, hours, budget)).get("id").asString();
	}
}
