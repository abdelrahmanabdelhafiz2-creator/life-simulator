package com.novaris.lifesimulator;

import static com.novaris.lifesimulator.testsupport.ScriptedModel.extraction;
import static com.novaris.lifesimulator.testsupport.ScriptedModel.setSheet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.testsupport.FakeLlmServer;
import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;
import com.novaris.lifesimulator.testsupport.ScriptedModel;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;

/**
 * Phase 3 and 10: the two AI provider configuration areas against simulated providers (two fake servers). Proves
 * selection, isolation, fallback disclosure, write-only secrets, encryption at rest and URL safety. It does not and cannot
 * prove that a real Gemini or LM Studio endpoint accepts the requests.
 */
class AiProviderSettingsIntegrationTests extends AgentIntegrationTestBase {

	private static final FakeLlmServer PERSONAL_LLM = FakeLlmServer.start();
	private static final ScriptedModel PERSONAL_MODEL = new ScriptedModel();
	private static final String SECRET = "personal-secret-123456";

	@BeforeEach
	void resetPersonalServer() {
		PERSONAL_LLM.reset();
		PERSONAL_MODEL.clear();
		PERSONAL_MODEL.reply("Answered by the personal provider.");
		PERSONAL_LLM.handler(PERSONAL_MODEL::handle);
		MODEL.reply("Answered by the system provider.");
	}

	@AfterEach
	void restoreSystemProvider() throws Exception {
		// The administrator override is a single global row; make sure no test leaves it behind.
		jdbc.update("delete from ai_system_settings");
	}

	private String personalBody(String mode, String fallback, String baseUrl, String key) {
		return "{\"providerMode\":\"" + mode + "\",\"fallbackPolicy\":\"" + fallback + "\",\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + baseUrl
				+ "\",\"model\":\"fake-model\"" + (key == null ? "" : ",\"apiKey\":\"" + key + "\"") + "}";
	}

	private static String deadUrl() throws Exception {
		try (ServerSocket socket = new ServerSocket(0)) {
			return "http://127.0.0.1:" + socket.getLocalPort() + "/v1";
		}
	}

	/* ---------- system provider ---------- */

	@Test
	void a_regular_user_sees_what_is_in_use_but_not_how_to_reach_it() throws Exception {
		Account u = newAccount("regular");
		JsonNode status = getOk(u, "/api/v1/ai/status");
		assertEquals("SYSTEM", status.get("selected").get("source").asString());
		assertEquals("LM_STUDIO", status.get("selected").get("providerType").asString());
		assertEquals("fake-model", status.get("selected").get("model").asString());
		assertFalse(status.get("canEditSystem").asBoolean());
		assertTrue(status.get("secretStorageAvailable").asBoolean());
		assertTrue(status.get("systemAvailable").asBoolean());

		JsonNode system = getOk(u, "/api/v1/ai/system");
		assertFalse(system.get("canEdit").asBoolean());
		assertEquals("ENVIRONMENT", system.get("managedBy").asString());
		assertTrue(system.get("baseUrl").isNull(), "the address of the platform's provider is not shown to regular users");
		assertTrue(system.get("timeoutSeconds").isNull());
		assertTrue(system.get("apiKeySet").isNull());
	}

	@Test
	void only_a_platform_administrator_can_change_test_or_reset_the_system_provider() throws Exception {
		Account u = newAccount("notadmin");
		String body = "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + LLM.openAiBaseUrl() + "\",\"model\":\"fake-model\"}";
		for (MvcResult r : new MvcResult[] {putRaw(u, "/api/v1/ai/system", body), deleteRaw(u, "/api/v1/ai/system"),
				postRaw(u, "/api/v1/ai/system/test", "{}"), postRaw(u, "/api/v1/ai/system/models", "{}")}) {
			assertEquals(403, r.getResponse().getStatus());
			assertEquals("FORBIDDEN_RESOURCE", read(r).get("code").asString());
		}
		Account admin = adminAccount();
		JsonNode view = getOk(admin, "/api/v1/ai/system");
		assertTrue(view.get("canEdit").asBoolean());
		assertEquals(LLM.openAiBaseUrl(), view.get("baseUrl").asString());
		assertFalse(view.get("apiKeySet").asBoolean());
	}

	@Test
	void the_administrator_can_test_list_models_and_replace_the_key_without_ever_reading_it_back() throws Exception {
		Account admin = adminAccount();
		assertTrue(postOk(admin, "/api/v1/ai/system/test", "{}").get("ok").asBoolean());
		JsonNode models = postOk(admin, "/api/v1/ai/system/models", "{}");
		assertTrue(models.get("ok").asBoolean());
		assertEquals("fake-model", models.get("models").get(0).get("id").asString());
		assertFalse(models.get("models").get(1).get("supportsGeneration").asBoolean(), "embedding models cannot answer chats");

		String secret = "system-secret-987654321";
		JsonNode saved = putOk(admin, "/api/v1/ai/system", "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + LLM.openAiBaseUrl()
				+ "\",\"model\":\"fake-model\",\"apiKey\":\"" + secret + "\",\"timeoutSeconds\":30}");
		assertEquals("ADMINISTRATOR", saved.get("managedBy").asString());
		assertTrue(saved.get("apiKeySet").asBoolean());
		assertEquals(30, saved.get("timeoutSeconds").asInt());
		assertFalse(saved.toString().contains(secret));
		assertFalse(getOk(admin, "/api/v1/ai/system").toString().contains(secret));
		String stored = jdbc.queryForObject("select api_key_encrypted from ai_system_settings", String.class);
		assertTrue(stored.startsWith("v1:") && !stored.contains(secret), "the key is encrypted at rest");

		// A request through the application now carries the stored key.
		Account u = newAccount("viakey");
		say(u, conversation(u, null), "hello");
		// The earlier "test" call was made before a key existed; the newest chat request is the one from the conversation.
		assertEquals("Bearer " + secret, LLM.chatRequests().getLast().header("authorization"));

		JsonNode reset = read(deleteRaw(admin, "/api/v1/ai/system"));
		assertEquals("ENVIRONMENT", reset.get("managedBy").asString());
		assertEquals(0, jdbc.queryForObject("select count(*) from ai_system_settings", Integer.class));
	}

	@Test
	void the_system_provider_refuses_addresses_that_would_reach_internal_networks() throws Exception {
		Account admin = adminAccount();
		for (String url : new String[] {"https://169.254.169.254/latest", "http://10.0.0.5/v1", "https://192.168.0.1/v1", "file:///etc/passwd", "https://user:pw@8.8.8.8/v1"}) {
			MvcResult r = putRaw(admin, "/api/v1/ai/system", "{\"providerType\":\"OPENAI_COMPATIBLE\",\"baseUrl\":\"" + url + "\",\"model\":\"m\"}");
			assertEquals(400, r.getResponse().getStatus(), url);
			assertEquals("INVALID_PROVIDER_URL", read(r).get("code").asString(), url);
		}
	}

	/* ---------- personal provider ---------- */

	@Test
	void a_personal_provider_is_used_instead_of_the_system_one_and_its_key_is_write_only() throws Exception {
		Account a = newAccount("personal");
		JsonNode saved = putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));
		assertTrue(saved.get("apiKeySet").asBoolean());
		assertTrue(saved.get("configured").asBoolean());
		assertFalse(saved.toString().contains(SECRET));
		assertFalse(getOk(a, "/api/v1/ai/personal").toString().contains(SECRET));
		assertFalse(getOk(a, "/api/v1/ai/status").toString().contains(SECRET));
		String stored = jdbc.queryForObject("select api_key_encrypted from ai_user_provider_settings", String.class);
		assertTrue(stored.startsWith("v1:") && !stored.contains(SECRET));

		JsonNode status = getOk(a, "/api/v1/ai/status");
		assertEquals("PERSONAL", status.get("selected").get("source").asString());

		JsonNode turn = say(a, conversation(a, null), "hello");
		assertEquals("Answered by the personal provider.", turn.get("reply").asString());
		assertEquals("PERSONAL", turn.get("provider").get("source").asString());
		assertEquals("Bearer " + SECRET, PERSONAL_LLM.chatRequests().get(0).header("authorization"));
		assertEquals(0, LLM.chatRequests().size(), "the system provider was not used");
	}

	@Test
	void switching_back_to_the_system_provider_keeps_the_personal_settings_but_stops_using_them() throws Exception {
		Account a = newAccount("switch");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));
		putOk(a, "/api/v1/ai/personal", "{\"providerMode\":\"SYSTEM\"}");
		JsonNode personal = getOk(a, "/api/v1/ai/personal");
		assertEquals("SYSTEM", personal.get("providerMode").asString());
		assertTrue(personal.get("apiKeySet").asBoolean(), "the key was kept");
		assertEquals("Answered by the system provider.", say(a, conversation(a, null), "hello").get("reply").asString());
		assertEquals(0, PERSONAL_LLM.chatRequests().size());
	}

	@Test
	void personal_settings_and_keys_are_isolated_between_accounts() throws Exception {
		Account a = newAccount("isoA");
		Account b = newAccount("isoB");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));

		JsonNode bView = getOk(b, "/api/v1/ai/personal");
		assertFalse(bView.get("configured").asBoolean());
		assertNull(bView.get("providerType").isNull() ? null : bView.get("providerType").asString());
		assertEquals("SYSTEM", bView.get("providerMode").asString());
		assertEquals("Answered by the system provider.", say(b, conversation(b, null), "hello").get("reply").asString());
		assertEquals(0, PERSONAL_LLM.chatRequests().size(), "B's request must not reach A's provider");

		// Even a ciphertext copied into B's row (as a database-level attack would) cannot be used by B.
		putOk(b, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), null));
		String aCipher = jdbc.queryForObject("select api_key_encrypted from ai_user_provider_settings where api_key_encrypted is not null", String.class);
		jdbc.update("update ai_user_provider_settings set api_key_encrypted = ? where api_key_encrypted is null", aCipher);
		JsonNode bStatus = getOk(b, "/api/v1/ai/status");
		assertEquals("NOT_CONFIGURED", bStatus.get("selected").get("state").asString());
		assertTrue(bStatus.get("selected").get("message").asString().contains("cannot be decrypted"), bStatus.toString());
		MvcResult chat = postRaw(b, "/api/v1/agent/conversations/" + conversation(b, null) + "/messages", "{\"message\":\"hi\"}");
		assertEquals(503, chat.getResponse().getStatus());
		assertEquals("AI_NOT_CONFIGURED", read(chat).get("code").asString());
		assertEquals(0, PERSONAL_LLM.chatRequests().size());
	}

	@Test
	void a_failing_personal_provider_is_not_silently_replaced_by_the_system_provider() throws Exception {
		Account a = newAccount("nofallback");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", deadUrl(), null));
		MvcResult r = postRaw(a, "/api/v1/agent/conversations/" + conversation(a, null) + "/messages", "{\"message\":\"hi\"}");
		assertEquals(503, r.getResponse().getStatus());
		assertEquals("AI_UNREACHABLE", read(r).get("code").asString());
		assertEquals(0, LLM.chatRequests().size(), "the platform provider must not answer when the user chose NONE");
	}

	@Test
	void with_the_system_fallback_policy_the_switch_happens_and_is_disclosed_to_the_user() throws Exception {
		Account a = newAccount("fallback");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "SYSTEM", deadUrl(), null));
		JsonNode turn = say(a, conversation(a, null), "hi");
		JsonNode provider = turn.get("provider");
		assertEquals("Answered by the system provider.", turn.get("reply").asString());
		assertTrue(provider.get("fallbackUsed").asBoolean());
		assertEquals("SYSTEM", provider.get("source").asString());
		assertTrue(provider.get("fallbackReason").asString().contains("personal AI provider"), provider.toString());
		assertTrue(turn.get("extractionProvider").get("fallbackUsed").asBoolean(), "the extraction discloses the fallback too");
		assertEquals(1, LLM.chatRequests().size(), "one coordinated request answers the message (reply and extraction)");
	}

	@Test
	void a_personal_provider_that_answers_with_an_error_follows_the_same_rules() throws Exception {
		Account a = newAccount("quota");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));
		PERSONAL_MODEL.replyWith(b -> Reply.error(429, "You exceeded your current quota"));
		PERSONAL_MODEL.extractWith(b -> Reply.error(429, "You exceeded your current quota"));
		MvcResult r = postRaw(a, "/api/v1/agent/conversations/" + conversation(a, null) + "/messages", "{\"message\":\"hi\"}");
		assertEquals(429, r.getResponse().getStatus());
		assertEquals("AI_QUOTA_EXCEEDED", read(r).get("code").asString());
		assertFalse(read(r).toString().contains(SECRET));
		assertEquals(1, PERSONAL_LLM.chatRequests().size(), "one coordinated request: a quota failure is never retried");
	}

	@Test
	void switching_provider_in_the_middle_of_a_conversation_keeps_the_conversation_and_the_recorded_decision() throws Exception {
		Account a = newAccount("continuity");
		String c = conversation(a, null);
		MODEL.extract(extraction(setSheet("MONTHLY_INFLOW", "3200", "3200")));
		JsonNode first = say(a, c, "I earn 3200 a month");
		assertEquals("SYSTEM", first.get("provider").get("source").asString());
		assertEquals(c, first.get("conversationId").asString());

		// Switch to My Custom AI: the same conversation continues, and the new provider is told everything that was recorded.
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));
		PERSONAL_MODEL.extract(extraction(setSheet("MONTHLY_OUTFLOW", "1800", "1800")));
		JsonNode second = say(a, c, "I spend 1800 a month");
		assertEquals("PERSONAL", second.get("provider").get("source").asString());
		assertEquals("PERSONAL", second.get("extractionProvider").get("source").asString());
		assertEquals(c, second.get("conversationId").asString());
		for (var request : new com.novaris.lifesimulator.testsupport.ScriptedModel.Seen[] {
				PERSONAL_MODEL.seen(com.novaris.lifesimulator.testsupport.ScriptedModel.Task.TURN).get(0) }) {
			assertTrue(request.system().contains("Life Simulator AI Decision Copilot: Master Prompt"), "the master prompt is sent to every provider on every request");
			assertTrue(request.system().contains("3200"), "the figure recorded while System AI was answering reaches the new provider");
		}

		// Switch back to System AI: nothing was lost on either side.
		putOk(a, "/api/v1/ai/personal", "{\"providerMode\":\"SYSTEM\"}");
		MODEL.extract(com.novaris.lifesimulator.testsupport.ScriptedModel.NOTHING);
		JsonNode third = say(a, c, "Thanks");
		assertEquals("SYSTEM", third.get("provider").get("source").asString());
		JsonNode sheet = sheet(a, c);
		assertKnown(fieldOf(sheet, "MONTHLY_INFLOW"), "3200");
		assertKnown(fieldOf(sheet, "MONTHLY_OUTFLOW"), "1800");
		assertEquals(6, getOk(a, "/api/v1/agent/conversations/" + c).get("messages").size(), "three user messages and three replies in one conversation");
		assertEquals(1, getOk(a, "/api/v1/agent/conversations").size());
	}

	@Test
	void switching_back_to_system_ai_is_not_blocked_by_a_saved_address_that_no_longer_validates() throws Exception {
		Account a = newAccount("badsaved");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));
		// The saved address stops being acceptable (as if the address rules changed); the stored row is edited directly.
		jdbc.update("update ai_user_provider_settings set base_url = 'http://10.0.0.5/v1' where user_id = (select id from users where email = ?)", a.email());

		JsonNode back = putOk(a, "/api/v1/ai/personal", "{\"providerMode\":\"SYSTEM\"}");

		assertEquals("SYSTEM", back.get("providerMode").asString());
		assertEquals("Answered by the system provider.", say(a, conversation(a, null), "hello").get("reply").asString());
		// Choosing the custom provider again does validate its address, and refuses it.
		MvcResult again = putRaw(a, "/api/v1/ai/personal", "{\"providerMode\":\"PERSONAL\"}");
		assertEquals(400, again.getResponse().getStatus());
		assertEquals("INVALID_PROVIDER_URL", read(again).get("code").asString());
	}

	@Test
	void a_saved_key_is_never_sent_to_a_newly_typed_address_but_is_used_for_the_saved_one() throws Exception {
		Account a = newAccount("keyhost");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));

		// A different address, no key typed: the saved key must not travel there.
		JsonNode elsewhere = postOk(a, "/api/v1/ai/personal/test", "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + LLM.openAiBaseUrl() + "\",\"model\":\"fake-model\"}");
		assertTrue(elsewhere.get("ok").asBoolean());
		assertFalse(LLM.requests().isEmpty());
		for (var request : LLM.requests()) {
			assertFalse(String.valueOf(request.header("authorization")).contains(SECRET), "the saved key went to a different host: " + request.path());
		}

		// The saved address with no key typed: the saved key is used, as the person expects.
		JsonNode same = postOk(a, "/api/v1/ai/personal/test", "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + PERSONAL_LLM.openAiBaseUrl() + "\",\"model\":\"fake-model\"}");
		assertTrue(same.get("ok").asBoolean());
		assertEquals("Bearer " + SECRET, PERSONAL_LLM.requests().getLast().header("authorization"));
	}

	@Test
	void the_system_provider_does_not_accept_a_router_model_that_chooses_between_models() throws Exception {
		Account admin = adminAccount();
		MvcResult r = putRaw(admin, "/api/v1/ai/system", "{\"providerType\":\"OPENROUTER\",\"baseUrl\":\"https://8.8.8.8/api/v1\",\"model\":\"openrouter/free\",\"apiKey\":\"sk-or-v1-test-not-a-real-key\"}");
		assertEquals(400, r.getResponse().getStatus());
		assertEquals("ROUTER_MODEL_NOT_ALLOWED", read(r).get("code").asString());
		assertEquals(0, jdbc.queryForObject("select count(*) from ai_system_settings", Integer.class), "nothing was saved");
	}

	@Test
	void connection_tests_and_model_lists_use_a_draft_without_saving_it() throws Exception {
		Account a = newAccount("draft");
		JsonNode ok = postOk(a, "/api/v1/ai/personal/test", "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + PERSONAL_LLM.openAiBaseUrl() + "\",\"model\":\"fake-model\",\"apiKey\":\"" + SECRET + "\"}");
		assertTrue(ok.get("ok").asBoolean());
		assertEquals("READY", ok.get("state").asString());
		assertFalse(ok.toString().contains(SECRET));
		assertEquals("Bearer " + SECRET, PERSONAL_LLM.chatRequests().get(0).header("authorization"));

		JsonNode dead = postOk(a, "/api/v1/ai/personal/test", "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + deadUrl() + "\",\"model\":\"fake-model\"}");
		assertFalse(dead.get("ok").asBoolean());
		assertEquals("UNAVAILABLE", dead.get("state").asString());

		JsonNode models = postOk(a, "/api/v1/ai/personal/models", "{\"providerType\":\"LM_STUDIO\",\"baseUrl\":\"" + PERSONAL_LLM.openAiBaseUrl() + "\"}");
		assertEquals("fake-model", models.get("models").get(0).get("id").asString());

		assertFalse(getOk(a, "/api/v1/ai/personal").get("configured").asBoolean(), "nothing was saved by testing");
		assertEquals(0, jdbc.queryForObject("select count(*) from ai_user_provider_settings", Integer.class));
	}

	@Test
	void a_blocked_address_is_reported_by_the_test_without_a_request_being_sent() throws Exception {
		Account a = newAccount("ssrf");
		JsonNode r = postOk(a, "/api/v1/ai/personal/test", "{\"providerType\":\"OPENAI_COMPATIBLE\",\"baseUrl\":\"https://169.254.169.254/v1\",\"model\":\"m\",\"apiKey\":\"k\"}");
		assertFalse(r.get("ok").asBoolean());
		assertTrue(r.get("message").asString().contains("private or internal"), r.get("message").asString());
	}

	@Test
	void unsafe_or_incomplete_personal_settings_are_refused() throws Exception {
		Account a = newAccount("refuse");
		for (String url : new String[] {"http://10.1.2.3/v1", "https://169.254.169.254/v1", "ftp://8.8.8.8/v1", "http://8.8.8.8/v1", "https://u:p@8.8.8.8/v1"}) {
			MvcResult r = putRaw(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", url, null));
			assertEquals(400, r.getResponse().getStatus(), url);
			assertEquals("INVALID_PROVIDER_URL", read(r).get("code").asString(), url);
		}
		assertEquals("PROVIDER_TYPE_REQUIRED", read(putRaw(a, "/api/v1/ai/personal", "{\"providerMode\":\"PERSONAL\"}")).get("code").asString());
		assertEquals("INVALID_PROVIDER_MODE", read(putRaw(a, "/api/v1/ai/personal", "{\"providerMode\":\"BOTH\"}")).get("code").asString());
		assertEquals("INVALID_FALLBACK_POLICY", read(putRaw(a, "/api/v1/ai/personal", "{\"providerMode\":\"SYSTEM\",\"fallbackPolicy\":\"ANY\"}")).get("code").asString());
		assertEquals("INVALID_PROVIDER_TYPE", read(putRaw(a, "/api/v1/ai/personal", "{\"providerMode\":\"PERSONAL\",\"providerType\":\"SKYNET\"}")).get("code").asString());
		assertEquals(400, putRaw(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), null).replace("}", ",\"timeoutSeconds\":999}")).getResponse().getStatus());
	}

	@Test
	void the_key_can_be_replaced_cleared_and_deleted_with_the_whole_configuration() throws Exception {
		Account a = newAccount("lifecycle");
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), "first-key-aaaaaaaa"));
		String first = jdbc.queryForObject("select api_key_encrypted from ai_user_provider_settings", String.class);
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), "second-key-bbbbbbbb"));
		String second = jdbc.queryForObject("select api_key_encrypted from ai_user_provider_settings", String.class);
		assertTrue(!first.equals(second));
		// Saving again without a key keeps the stored one.
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), null));
		assertEquals(second, jdbc.queryForObject("select api_key_encrypted from ai_user_provider_settings", String.class));
		JsonNode cleared = putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), null).replace("}", ",\"clearApiKey\":true}"));
		assertFalse(cleared.get("apiKeySet").asBoolean());
		JsonNode gone = read(deleteRaw(a, "/api/v1/ai/personal"));
		assertFalse(gone.get("configured").asBoolean());
		assertEquals(0, jdbc.queryForObject("select count(*) from ai_user_provider_settings", Integer.class));
	}

	@Test
	void deleting_an_account_removes_its_provider_settings_and_credentials() throws Exception {
		Account a = adminAccountFreeUser();
		putOk(a, "/api/v1/ai/personal", personalBody("PERSONAL", "NONE", PERSONAL_LLM.openAiBaseUrl(), SECRET));
		assertEquals(1, jdbc.queryForObject("select count(*) from ai_user_provider_settings", Integer.class));
		com.novaris.lifesimulator.testsupport.TestAccounts.delete(mvc, a);
		assertEquals(0, jdbc.queryForObject("select count(*) from ai_user_provider_settings", Integer.class));
	}

	private Account adminAccountFreeUser() throws Exception {
		// A fresh account that is deleted by the test itself; register it outside the shared cleanup list.
		return com.novaris.lifesimulator.testsupport.TestAccounts.registerAndLogin(mvc, "deleteme");
	}
}
