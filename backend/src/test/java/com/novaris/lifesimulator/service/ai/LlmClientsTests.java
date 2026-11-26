package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmResponse;
import com.novaris.lifesimulator.service.ai.LlmClient.ModelInfo;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;
import com.novaris.lifesimulator.testsupport.FakeLlmServer;
import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adapter behaviour against a scripted HTTP server on loopback. These are <b>mocked-provider</b> tests: they prove
 * request construction, response parsing, error mapping and credential handling, not that a real provider accepts the
 * request (see GeminiLiveIntegrationTests for that).
 */
class LlmClientsTests {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static FakeLlmServer server;
	private final OpenAiCompatibleClient openAi = new OpenAiCompatibleClient();
	private final GeminiClient gemini = new GeminiClient();

	@BeforeAll
	static void startServer() {
		server = FakeLlmServer.start();
	}

	@AfterAll
	static void stopServer() {
		server.close();
	}

	@AfterEach
	void resetServer() {
		server.reset();
	}

	private ProviderConfig lmStudio(String key) {
		return new ProviderConfig(Source.SYSTEM, ProviderType.LM_STUDIO, Protocol.OPENAI_CHAT_COMPLETIONS,
				server.openAiBaseUrl(), key, "fake-model", Duration.ofSeconds(5));
	}

	private ProviderConfig geminiConfig(String key) {
		return new ProviderConfig(Source.SYSTEM, ProviderType.GEMINI, Protocol.GEMINI_GENERATE_CONTENT,
				server.geminiBaseUrl(), key, "gemini-test", Duration.ofSeconds(5));
	}

	private static LlmRequest request(boolean json) {
		return new LlmRequest("You are a test.", List.of(LlmMessage.user("hello"), LlmMessage.assistant("hi"), LlmMessage.user("again")), json, null, 256);
	}

	/* ---------- OpenAI-compatible (LM Studio) ---------- */

	@Test
	void openai_adapter_builds_the_chat_completions_request_and_parses_the_answer() {
		server.handler(r -> Reply.chat("{\"ok\":true}"));
		LlmResponse response = openAi.generate(lmStudio(null), request(true));

		assertEquals("{\"ok\":true}", response.text());
		assertEquals(11, response.promptTokens());
		assertEquals(7, response.completionTokens());
		var sent = server.chatRequests().get(0);
		assertEquals("POST", sent.method());
		assertEquals("/v1/chat/completions", sent.path());
		JsonNode body = JSON.readTree(sent.body());
		assertEquals("fake-model", body.get("model").asString());
		assertEquals("system", body.get("messages").get(0).get("role").asString());
		assertEquals("assistant", body.get("messages").get(2).get("role").asString());
		assertEquals(4, body.get("messages").size());
		assertEquals(256, body.get("max_tokens").asInt());
		assertFalse(body.get("stream").asBoolean());
		// LM Studio rejects response_format json_object, so it must only be sent to api.openai.com.
		assertFalse(body.has("response_format"));
	}

	@Test
	void lm_studio_needs_no_authorization_header_but_a_configured_key_is_sent_as_bearer() {
		openAi.generate(lmStudio(null), request(false));
		assertNull(server.chatRequests().get(0).header("authorization"));
		server.reset();
		openAi.generate(lmStudio("local-token"), request(false));
		assertEquals("Bearer local-token", server.chatRequests().get(0).header("authorization"));
	}

	@Test
	void openai_adapter_lists_models_and_marks_embedding_models_as_not_generating() {
		List<ModelInfo> models = openAi.listModels(lmStudio(null));
		assertEquals(2, models.size());
		assertTrue(models.get(0).supportsGeneration());
		assertFalse(models.get(1).supportsGeneration());
	}

	@Test
	void openai_adapter_maps_http_failures_to_typed_errors() {
		Map<Integer, Failure> expected = Map.of(401, Failure.AUTH, 403, Failure.AUTH, 404, Failure.MODEL_UNAVAILABLE,
				408, Failure.TIMEOUT, 500, Failure.PROVIDER_ERROR, 503, Failure.PROVIDER_ERROR, 400, Failure.INVALID_REQUEST);
		expected.forEach((status, failure) -> {
			server.handler(r -> Reply.error(status, "boom"));
			LlmException e = assertThrows(LlmException.class, () -> openAi.generate(lmStudio(null), request(false)), "status " + status);
			assertEquals(failure, e.failure(), "status " + status);
			assertEquals(status, e.httpStatus());
		});
	}

	@Test
	void a_429_is_a_rate_limit_unless_the_body_talks_about_quota() {
		server.handler(r -> Reply.error(429, "Too many requests, slow down"));
		assertEquals(Failure.RATE_LIMITED, assertThrows(LlmException.class, () -> openAi.generate(lmStudio(null), request(false))).failure());
		server.handler(r -> Reply.error(429, "You exceeded your current quota, please check your plan and billing details"));
		assertEquals(Failure.QUOTA, assertThrows(LlmException.class, () -> openAi.generate(lmStudio(null), request(false))).failure());
	}

	@Test
	void an_empty_or_malformed_answer_is_a_bad_response_not_a_success() {
		server.handler(r -> Reply.json(200, "{\"choices\":[{\"message\":{\"content\":\"\"}}]}"));
		assertEquals(Failure.BAD_RESPONSE, assertThrows(LlmException.class, () -> openAi.generate(lmStudio(null), request(false))).failure());
		server.handler(r -> Reply.json(200, "this is not json"));
		assertEquals(Failure.BAD_RESPONSE, assertThrows(LlmException.class, () -> openAi.generate(lmStudio(null), request(false))).failure());
	}

	@Test
	void a_slow_provider_times_out() {
		server.handler(r -> Reply.delayed(Reply.chat("late"), 1500));
		ProviderConfig fast = new ProviderConfig(Source.SYSTEM, ProviderType.LM_STUDIO, Protocol.OPENAI_CHAT_COMPLETIONS,
				server.openAiBaseUrl(), null, "fake-model", Duration.ofMillis(300));
		assertEquals(Failure.TIMEOUT, assertThrows(LlmException.class, () -> openAi.generate(fast, request(false))).failure());
	}

	@Test
	void an_unreachable_provider_is_a_network_failure() throws Exception {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		ProviderConfig dead = new ProviderConfig(Source.SYSTEM, ProviderType.LM_STUDIO, Protocol.OPENAI_CHAT_COMPLETIONS,
				"http://127.0.0.1:" + closedPort + "/v1", null, "fake-model", Duration.ofSeconds(2));
		assertEquals(Failure.NETWORK, assertThrows(LlmException.class, () -> openAi.generate(dead, request(false))).failure());
	}

	@Test
	void redirects_are_never_followed() {
		server.handler(r -> new Reply(302, "", 0, Map.of("Location", "http://127.0.0.1:1/internal")));
		LlmException e = assertThrows(LlmException.class, () -> openAi.generate(lmStudio(null), request(false)));
		assertEquals(Failure.INVALID_REQUEST, e.failure());
		assertEquals(1, server.chatRequests().size());
	}

	@Test
	void a_missing_model_is_reported_before_any_request_is_sent() {
		ProviderConfig noModel = new ProviderConfig(Source.SYSTEM, ProviderType.LM_STUDIO, Protocol.OPENAI_CHAT_COMPLETIONS,
				server.openAiBaseUrl(), null, "", Duration.ofSeconds(2));
		assertEquals(Failure.NOT_CONFIGURED, assertThrows(LlmException.class, () -> openAi.generate(noModel, request(false))).failure());
		assertTrue(server.requests().isEmpty());
	}

	/* ---------- Gemini ---------- */

	@Test
	void gemini_adapter_builds_generate_content_and_authenticates_with_the_header_not_the_url() {
		server.handler(r -> Reply.gemini("{\"ok\":true}"));
		LlmResponse response = gemini.generate(geminiConfig("test-key-123"), request(true));

		assertEquals("{\"ok\":true}", response.text());
		var sent = server.chatRequests().get(0);
		assertEquals("/v1beta/models/gemini-test:generateContent", sent.path());
		assertEquals("test-key-123", sent.header("x-goog-api-key"));
		assertFalse(sent.path().contains("test-key-123"), "the key must never be placed in the URL");
		JsonNode body = JSON.readTree(sent.body());
		assertEquals("You are a test.", body.get("systemInstruction").get("parts").get(0).get("text").asString());
		assertEquals("user", body.get("contents").get(0).get("role").asString());
		assertEquals("model", body.get("contents").get(1).get("role").asString());
		assertEquals("application/json", body.get("generationConfig").get("responseMimeType").asString());
		assertEquals(256, body.get("generationConfig").get("maxOutputTokens").asInt());
		assertEquals(5, response.promptTokens());
	}

	@Test
	void gemini_adapter_accepts_a_model_name_with_the_models_prefix() {
		ProviderConfig prefixed = new ProviderConfig(Source.SYSTEM, ProviderType.GEMINI, Protocol.GEMINI_GENERATE_CONTENT,
				server.geminiBaseUrl(), "k", "models/gemini-test", Duration.ofSeconds(5));
		gemini.generate(prefixed, request(false));
		assertEquals("/v1beta/models/gemini-test:generateContent", server.chatRequests().get(0).path());
	}

	@Test
	void gemini_adapter_ignores_thought_parts_and_reports_blocked_prompts() {
		server.handler(r -> Reply.json(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"thinking...\"},{\"text\":\"answer\"}]}}]}"));
		assertEquals("answer", gemini.generate(geminiConfig("k"), request(false)).text());

		server.handler(r -> Reply.json(200, "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}"));
		LlmException blocked = assertThrows(LlmException.class, () -> gemini.generate(geminiConfig("k"), request(false)));
		assertEquals(Failure.BAD_RESPONSE, blocked.failure());
		assertTrue(blocked.getMessage().contains("SAFETY"));
	}

	@Test
	void gemini_adapter_lists_only_models_and_strips_the_prefix() {
		List<ModelInfo> models = gemini.listModels(geminiConfig("k"));
		assertEquals("fake-gemini", models.get(0).id());
		assertTrue(models.get(0).supportsGeneration());
		assertFalse(models.get(1).supportsGeneration());
	}

	@Test
	void gemini_requires_a_key_and_a_model() {
		assertEquals(Failure.NOT_CONFIGURED, assertThrows(LlmException.class, () -> gemini.generate(geminiConfig(null), request(false))).failure());
		ProviderConfig noModel = new ProviderConfig(Source.SYSTEM, ProviderType.GEMINI, Protocol.GEMINI_GENERATE_CONTENT,
				server.geminiBaseUrl(), "k", "", Duration.ofSeconds(2));
		assertEquals(Failure.NOT_CONFIGURED, assertThrows(LlmException.class, () -> gemini.generate(noModel, request(false))).failure());
	}

	@Test
	void gemini_retired_model_and_invalid_key_are_told_apart() {
		server.handler(r -> Reply.error(404, "This model models/gemini-test is no longer available to new users."));
		assertEquals(Failure.MODEL_UNAVAILABLE, assertThrows(LlmException.class, () -> gemini.generate(geminiConfig("k"), request(false))).failure());
		server.handler(r -> Reply.error(400, "API key not valid. Please pass a valid API key."));
		assertEquals(Failure.AUTH, assertThrows(LlmException.class, () -> gemini.generate(geminiConfig("k"), request(false))).failure());
		server.handler(r -> Reply.error(503, "This model is currently experiencing high demand."));
		assertEquals(Failure.PROVIDER_ERROR, assertThrows(LlmException.class, () -> gemini.generate(geminiConfig("k"), request(false))).failure());
	}

	@Test
	void a_provider_that_echoes_the_key_never_leaks_it_through_an_error_message() {
		String secret = "AIzaSyEXAMPLE-secret-key-value-0123456789";
		server.handler(r -> Reply.error(500, "internal error while handling key " + secret + " for the request"));
		LlmException e = assertThrows(LlmException.class, () -> gemini.generate(geminiConfig(secret), request(false)));
		assertFalse(e.getMessage().contains(secret), e.getMessage());
		assertTrue(e.getMessage().contains("***"));
	}

	@Test
	void provider_config_never_prints_its_key() {
		ProviderConfig config = geminiConfig("super-secret-key");
		assertFalse(config.toString().contains("super-secret-key"));
		assertTrue(config.toString().contains("apiKey=***"));
	}
}
