package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;
import com.novaris.lifesimulator.testsupport.FakeLlmServer;
import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * How the OpenAI-style adapter talks to OpenRouter and how it reads what OpenRouter answers, against a scripted server on
 * loopback. The error bodies below are the shapes OpenRouter really sent when the free model was probed (invalid key,
 * unknown model, rate limit); the server itself is a <b>test double</b>, so these tests prove request construction and
 * error mapping, not that OpenRouter accepts a request. The live check against OpenRouter is a separate, gated test.
 */
class OpenRouterClientTests {

	private static final String MODEL = "recursive/flint-v1.0:free";
	private static final String KEY = "sk-or-v1-0123456789abcdef0123456789abcdef";
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static FakeLlmServer server;
	private final OpenAiCompatibleClient client = new OpenAiCompatibleClient();

	@BeforeAll
	static void start() {
		server = FakeLlmServer.start();
	}

	@AfterAll
	static void stop() {
		server.close();
	}

	@AfterEach
	void reset() {
		server.reset();
	}

	private ProviderConfig config(String key, String model) {
		return new ProviderConfig(Source.SYSTEM, ProviderType.OPENROUTER, Protocol.OPENAI_CHAT_COMPLETIONS, server.openAiBaseUrl(), key, model,
				Duration.ofSeconds(5));
	}

	private static LlmRequest request(boolean json) {
		return new LlmRequest("You are a test.", List.of(LlmMessage.user("hello")), json, null, null);
	}

	private LlmException failure(Reply reply) {
		server.handler(r -> reply);
		return assertThrows(LlmException.class, () -> client.generate(config(KEY, MODEL), request(false)));
	}

	/* ---------- the request ---------- */

	@Test
	void the_request_names_exactly_the_configured_model_and_carries_the_key_and_the_application_title() {
		server.handler(r -> Reply.chat("OK"));

		LlmResponse response = client.generate(config(KEY, MODEL), request(false));

		assertEquals("OK", response.text());
		var sent = server.chatRequests().get(0);
		assertEquals("POST", sent.method());
		assertEquals("/v1/chat/completions", sent.path());
		assertEquals("Bearer " + KEY, sent.header("authorization"));
		assertEquals("Life Simulator", sent.header("x-title"));
		JsonNode body = JSON.readTree(sent.body());
		assertEquals(MODEL, body.get("model").asString(), "the model id is sent as configured: never a router id, never another model");
		assertFalse(sent.body().contains("openrouter/"), "no router or fallback model is ever named");
		assertFalse(body.has("models"), "no list of alternative models is sent, so OpenRouter cannot route between models");
		assertFalse(body.has("route"));
		assertFalse(body.get("stream").asBoolean());
	}

	@Test
	void a_structured_request_asks_for_a_json_object_and_a_plain_one_does_not() {
		server.handler(r -> Reply.chat("{\"ok\":true}"));
		client.generate(config(KEY, MODEL), request(true));
		JsonNode structured = JSON.readTree(server.chatRequests().get(0).body());
		assertEquals("json_object", structured.get("response_format").get("type").asString());

		server.reset();
		server.handler(r -> Reply.chat("plain text"));
		client.generate(config(KEY, MODEL), request(false));
		assertFalse(JSON.readTree(server.chatRequests().get(0).body()).has("response_format"));
	}

	@Test
	void the_application_title_is_sent_only_to_openrouter() {
		server.handler(r -> Reply.chat("OK"));
		ProviderConfig lmStudio = new ProviderConfig(Source.SYSTEM, ProviderType.LM_STUDIO, Protocol.OPENAI_CHAT_COMPLETIONS, server.openAiBaseUrl(), null,
				"local", Duration.ofSeconds(5));

		client.generate(lmStudio, request(false));

		assertNull(server.chatRequests().get(0).header("x-title"));
	}

	@Test
	void openrouter_needs_a_key_and_a_model_and_nothing_is_sent_without_them() {
		LlmException noKey = assertThrows(LlmException.class, () -> client.generate(config(null, MODEL), request(false)));
		assertEquals(Failure.NOT_CONFIGURED, noKey.failure());
		LlmException noModel = assertThrows(LlmException.class, () -> client.generate(config(KEY, ""), request(false)));
		assertEquals(Failure.NOT_CONFIGURED, noModel.failure());
		assertTrue(server.requests().isEmpty());
	}

	@Test
	void listing_models_uses_the_key_and_the_title_too() {
		server.handler(r -> Reply.json(200, "{\"data\":[{\"id\":\"" + MODEL + "\"},{\"id\":\"some/embed-model\"}]}"));

		var models = client.listModels(config(KEY, MODEL));

		assertEquals(2, models.size());
		assertTrue(models.get(0).supportsGeneration());
		assertFalse(models.get(1).supportsGeneration());
		assertEquals("Bearer " + KEY, server.requests().get(0).header("authorization"));
		assertEquals("Life Simulator", server.requests().get(0).header("x-title"));
	}

	/* ---------- the answer ---------- */

	@Test
	void the_model_that_answered_is_reported_so_a_silent_switch_would_be_visible() {
		server.handler(r -> Reply.json(200, "{\"id\":\"gen-1\",\"model\":\"" + MODEL + "\",\"provider\":\"Recursive\",\"choices\":[{\"message\":{\"role\":\"assistant\","
				+ "\"content\":\"OK\",\"reasoning\":\"thinking about it\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":3}}"));

		LlmResponse response = client.generate(config(KEY, MODEL), request(false));

		assertEquals("OK", response.text(), "the reasoning field is not part of the answer");
		assertEquals(MODEL, response.model());
		assertEquals(9, response.promptTokens());
	}

	@Test
	void an_answer_with_reasoning_but_no_content_is_a_bad_response_not_a_success() {
		LlmException e = failure(Reply.json(200, "{\"model\":\"" + MODEL + "\",\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"\","
				+ "\"reasoning\":\"I was still thinking when the token budget ran out\"},\"finish_reason\":\"length\"}]}"));

		assertEquals(Failure.BAD_RESPONSE, e.failure());
		assertFalse(e.getMessage().contains("still thinking"), "the hidden reasoning is never shown");
	}

	@Test
	void an_answer_that_is_not_json_or_has_no_choices_is_a_bad_response() {
		assertEquals(Failure.BAD_RESPONSE, failure(Reply.json(200, "<html>gateway error</html>")).failure());
		assertEquals(Failure.BAD_RESPONSE, failure(Reply.json(200, "{\"id\":\"gen-1\"}")).failure());
		assertEquals(Failure.BAD_RESPONSE, failure(Reply.json(200, "{\"choices\":[]}")).failure());
	}

	/* ---------- the errors (the bodies OpenRouter really sends) ---------- */

	@Test
	void an_invalid_key_is_an_authentication_failure_and_is_not_retried_by_the_adapter() {
		LlmException e = failure(Reply.json(401, "{\"error\":{\"message\":\"User not found.\",\"code\":401}}"));

		assertEquals(Failure.AUTH, e.failure());
		assertEquals(401, e.httpStatus());
		assertEquals(1, server.chatRequests().size());
	}

	@Test
	void a_model_id_that_does_not_exist_is_reported_as_an_unavailable_model() {
		LlmException invalid = failure(Reply.json(400, "{\"error\":{\"message\":\"nonexistent/model-v9 is not a valid model ID\",\"code\":400}}"));
		assertEquals(Failure.MODEL_UNAVAILABLE, invalid.failure());

		LlmException noEndpoints = failure(Reply.json(404, "{\"error\":{\"message\":\"No endpoints found for recursive/flint-v1.0:free.\",\"code\":404}}"));
		assertEquals(Failure.MODEL_UNAVAILABLE, noEndpoints.failure());
	}

	@Test
	void missing_credits_are_a_quota_failure() {
		assertEquals(Failure.QUOTA, failure(Reply.json(402, "{\"error\":{\"message\":\"Insufficient credits\",\"code\":402}}")).failure());
	}

	@Test
	void a_rate_limit_and_a_used_up_free_tier_are_told_apart() {
		LlmException rate = failure(Reply.json(429, "{\"error\":{\"message\":\"Provider returned error\",\"code\":429}}"));
		assertEquals(Failure.RATE_LIMITED, rate.failure());

		LlmException daily = failure(Reply.json(429, "{\"error\":{\"message\":\"Rate limit exceeded: free-models-per-day. Add 10 credits to unlock 1000 free model requests per day\",\"code\":429}}"));
		assertEquals(Failure.QUOTA, daily.failure());
	}

	@Test
	void the_providers_own_wait_hint_is_kept_from_the_header() {
		LlmException e = failure(new Reply(429, "{\"error\":{\"message\":\"slow down\",\"code\":429}}", 0, Map.of("Retry-After", "30")));

		assertEquals(Failure.RATE_LIMITED, e.failure());
		assertEquals(30_000L, e.retryAfterMillis());
	}

	@Test
	void the_reset_time_in_the_rate_limit_header_or_in_the_error_body_is_turned_into_a_wait() {
		long reset = System.currentTimeMillis() + 20_000;
		LlmException fromHeader = failure(new Reply(429, "{\"error\":{\"message\":\"slow down\",\"code\":429}}", 0, Map.of("X-RateLimit-Reset", String.valueOf(reset))));
		assertNotNull(fromHeader.retryAfterMillis());
		assertTrue(fromHeader.retryAfterMillis() > 5_000 && fromHeader.retryAfterMillis() <= 20_000, String.valueOf(fromHeader.retryAfterMillis()));

		String body = "{\"error\":{\"message\":\"Provider returned error\",\"code\":429,\"metadata\":{\"headers\":{\"X-RateLimit-Reset\":\"" + reset + "\"}}}}";
		LlmException fromBody = failure(Reply.json(429, body));
		assertNotNull(fromBody.retryAfterMillis());
		assertTrue(fromBody.retryAfterMillis() > 5_000 && fromBody.retryAfterMillis() <= 20_000, String.valueOf(fromBody.retryAfterMillis()));

		LlmException none = failure(Reply.json(429, "{\"error\":{\"message\":\"slow down\",\"code\":429}}"));
		assertNull(none.retryAfterMillis(), "no hint means none is invented");
	}

	@Test
	void a_http_200_that_carries_an_error_object_is_a_failure_and_never_a_success() {
		LlmException rate = failure(Reply.json(200, "{\"error\":{\"message\":\"Provider returned error\",\"code\":429}}"));
		assertEquals(Failure.RATE_LIMITED, rate.failure());

		LlmException upstream = failure(Reply.json(200, "{\"error\":{\"message\":\"Upstream failed\",\"code\":502}}"));
		assertEquals(Failure.PROVIDER_ERROR, upstream.failure());

		LlmException noCode = failure(Reply.json(200, "{\"error\":{\"message\":\"something went wrong\"}}"));
		assertEquals(Failure.PROVIDER_ERROR, noCode.failure());
	}

	@Test
	void a_server_error_is_a_provider_error_and_the_key_is_removed_from_whatever_it_echoes() {
		LlmException e = failure(Reply.json(500, "{\"error\":{\"message\":\"failed for " + KEY + " while Authorization: Bearer " + KEY + "\",\"code\":500}}"));

		assertEquals(Failure.PROVIDER_ERROR, e.failure());
		assertFalse(e.getMessage().contains(KEY), e.getMessage());
		assertFalse(e.getMessage().contains("0123456789abcdef"), e.getMessage());
	}

	@Test
	void an_openrouter_style_key_is_removed_even_when_it_is_not_the_configured_one() {
		LlmException e = failure(Reply.json(500, "{\"error\":{\"message\":\"another key sk-or-v1-ffffffffffffffffffffffff leaked\"}}"));

		assertFalse(e.getMessage().contains("ffffffffffffffff"), e.getMessage());
		assertTrue(e.getMessage().contains("sk-or-v1-***"), e.getMessage());
	}

	@Test
	void a_slow_openrouter_times_out_and_an_unreachable_one_is_a_network_failure() {
		server.handler(r -> Reply.delayed(Reply.chat("late"), 1500));
		ProviderConfig fast = new ProviderConfig(Source.SYSTEM, ProviderType.OPENROUTER, Protocol.OPENAI_CHAT_COMPLETIONS, server.openAiBaseUrl(), KEY, MODEL,
				Duration.ofMillis(300));
		assertEquals(Failure.TIMEOUT, assertThrows(LlmException.class, () -> client.generate(fast, request(false))).failure());

		ProviderConfig dead = new ProviderConfig(Source.SYSTEM, ProviderType.OPENROUTER, Protocol.OPENAI_CHAT_COMPLETIONS, "http://127.0.0.1:1/v1", KEY, MODEL,
				Duration.ofSeconds(2));
		assertEquals(Failure.NETWORK, assertThrows(LlmException.class, () -> client.generate(dead, request(false))).failure());
	}

	/**
	 * Found with the real provider: OpenRouter answers 200 at once and pads the body with blanks while the model thinks, so a
	 * timeout that only covers the wait for the headers never fires and one stuck request holds a slot of the shared key
	 * for as long as the model takes. The timeout must cover the whole answer.
	 */
	@Test
	void a_provider_that_sends_its_headers_at_once_and_then_goes_quiet_is_cut_off_at_the_timeout() {
		server.handler(r -> Reply.stalled(Reply.chat("late"), 6_000));
		ProviderConfig fast = new ProviderConfig(Source.SYSTEM, ProviderType.OPENROUTER, Protocol.OPENAI_CHAT_COMPLETIONS, server.openAiBaseUrl(), KEY, MODEL,
				Duration.ofMillis(500));

		long started = System.nanoTime();
		LlmException e = assertThrows(LlmException.class, () -> client.generate(fast, request(false)));
		long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

		assertEquals(Failure.TIMEOUT, e.failure(), e.getMessage());
		assertTrue(elapsedMillis < 3_000, "the call must end at its timeout, not when the provider finally finishes (took " + elapsedMillis + " ms)");
	}

	@Test
	void a_slow_but_complete_answer_inside_the_timeout_is_still_accepted() {
		server.handler(r -> Reply.stalled(Reply.chat("done"), 300));
		ProviderConfig config = new ProviderConfig(Source.SYSTEM, ProviderType.OPENROUTER, Protocol.OPENAI_CHAT_COMPLETIONS, server.openAiBaseUrl(), KEY, MODEL,
				Duration.ofSeconds(5));
		assertEquals("done", client.generate(config, request(false)).text());
	}

	@Test
	void redirects_are_never_followed() {
		server.handler(r -> new Reply(302, "", 0, Map.of("Location", "http://127.0.0.1:1/internal")));
		assertEquals(Failure.INVALID_REQUEST, assertThrows(LlmException.class, () -> client.generate(config(KEY, MODEL), request(false))).failure());
		assertEquals(1, server.chatRequests().size());
	}
}
