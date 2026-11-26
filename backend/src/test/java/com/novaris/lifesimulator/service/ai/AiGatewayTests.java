package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.ai.AiGateway.Result;
import com.novaris.lifesimulator.service.ai.AiSettingsService.Selection;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmResponse;
import com.novaris.lifesimulator.service.ai.LlmClient.ModelInfo;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

/** Selection, retry and fallback rules of the gateway, with scripted adapters (no network, no database). */
class AiGatewayTests {

	/** An adapter whose answers are scripted per provider model name. */
	static final class ScriptedClient implements LlmClient {
		final List<String> calls = new ArrayList<>();
		final java.util.Map<String, List<Function<LlmRequest, LlmResponse>>> script = new java.util.HashMap<>();
		List<ModelInfo> models = List.of(new ModelInfo("embed-x", "embed-x", false), new ModelInfo("loaded-model", "loaded-model", true));

		void on(String model, Function<LlmRequest, LlmResponse> step) {
			script.computeIfAbsent(model, k -> new ArrayList<>()).add(step);
		}

		@Override
		public Protocol protocol() { return Protocol.OPENAI_CHAT_COMPLETIONS; }

		@Override
		public LlmResponse generate(ProviderConfig config, LlmRequest request) {
			calls.add(config.source() + ":" + config.model());
			List<Function<LlmRequest, LlmResponse>> steps = script.get(config.model());
			if (steps == null || steps.isEmpty()) {
				throw new IllegalStateException("no script for " + config.model());
			}
			Function<LlmRequest, LlmResponse> step = steps.size() > 1 ? steps.remove(0) : steps.get(0);
			return step.apply(request);
		}

		@Override
		public List<ModelInfo> listModels(ProviderConfig config) { return models; }
	}

	private static LlmResponse ok(String text) { return new LlmResponse(text, "m", 1, 1, 5); }

	private static Function<LlmRequest, LlmResponse> fail(Failure f, String message) {
		return r -> { throw new LlmException(f, message); };
	}

	private final UUID userId = UUID.randomUUID();
	private final ScriptedClient client = new ScriptedClient();
	private AiSettingsService settings;
	private AiGateway gateway;
	private PlatformAiGuard guard;
	private final ProviderHealth health = new ProviderHealth();
	private final LlmRequest request = new LlmRequest("sys", List.of(LlmMessage.user("hi")), false, null, null);

	private static ProviderConfig config(Source source, ProviderType type, String model) {
		return new ProviderConfig(source, type, Protocol.OPENAI_CHAT_COMPLETIONS, "http://127.0.0.1:9/v1", "k", model, Duration.ofSeconds(5));
	}

	@BeforeEach
	void setUp() {
		settings = mock(AiSettingsService.class);
		when(settings.clientFor(any())).thenReturn(client);
		AiProperties properties = new AiProperties();
		properties.setRetryAttempts(2);
		properties.setRetryBackoffMillis(0);
		CurrentUserService currentUser = mock(CurrentUserService.class);
		when(currentUser.requireUserId()).thenReturn(userId);
		guard = new PlatformAiGuard(properties, java.time.Clock.systemUTC());
		gateway = new AiGateway(settings, new BaseUrlValidator(properties), health, properties, currentUser,
				new AiUsageLimiter(properties, java.time.Clock.systemUTC()), guard);
	}

	private void select(Source source, ProviderConfig primary, String fallback, ProviderConfig system, String problem) {
		when(settings.selection(userId)).thenReturn(new Selection(source, primary, problem, fallback, system));
	}

	@Test
	void the_selected_provider_answers_and_is_reported() {
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.SYSTEM, system, "NONE", system, null);
		client.on("sys-model", r -> ok("hello"));

		Result result = gateway.generate(request);

		assertEquals("hello", result.response().text());
		assertFalse(result.fallbackUsed());
		assertEquals("GEMINI / sys-model (system)", result.providerLabel());
	}

	@Test
	void nothing_configured_is_an_error_not_an_invented_answer() {
		select(Source.SYSTEM, null, "NONE", null, "The system AI provider is not configured.");
		LlmException e = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertEquals(Failure.NOT_CONFIGURED, e.failure());
		assertTrue(client.calls.isEmpty());
	}

	@Test
	void a_transient_provider_error_is_retried_and_then_succeeds() {
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.SYSTEM, system, "NONE", system, null);
		client.on("sys-model", fail(Failure.PROVIDER_ERROR, "high demand"));
		client.on("sys-model", fail(Failure.PROVIDER_ERROR, "still busy"));
		client.on("sys-model", r -> ok("third time"));

		assertEquals("third time", gateway.generate(request).response().text());
		assertEquals(3, client.calls.size());
	}

	@Test
	void retries_stop_after_the_configured_number_of_attempts() {
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.SYSTEM, system, "NONE", system, null);
		client.on("sys-model", fail(Failure.PROVIDER_ERROR, "still down"));

		LlmException e = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertEquals(Failure.PROVIDER_ERROR, e.failure());
		assertEquals(3, client.calls.size());
	}

	@Test
	void credential_quota_and_model_problems_are_not_retried() {
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.SYSTEM, system, "NONE", system, null);
		// A rate limit is not retried either: repeating the request only burns quota the provider just said is used.
		for (Failure f : List.of(Failure.AUTH, Failure.QUOTA, Failure.RATE_LIMITED, Failure.MODEL_UNAVAILABLE, Failure.TIMEOUT, Failure.BAD_RESPONSE)) {
			client.calls.clear();
			client.script.clear();
			client.on("sys-model", fail(f, "nope"));
			assertEquals(f, assertThrows(LlmException.class, () -> gateway.generate(request)).failure());
			assertEquals(1, client.calls.size(), f.name());
		}
	}

	@Test
	void a_rate_limit_from_the_shared_openrouter_provider_pauses_every_call_without_contacting_it_again() {
		ProviderConfig openrouter = config(Source.SYSTEM, ProviderType.OPENROUTER, "recursive/flint-v1.0:free");
		select(Source.SYSTEM, openrouter, "NONE", openrouter, null);
		client.on("recursive/flint-v1.0:free", r -> { throw new LlmException(Failure.RATE_LIMITED, 429, "slow down", 60_000L); });

		assertEquals(Failure.RATE_LIMITED, assertThrows(LlmException.class, () -> gateway.generate(request)).failure());
		assertEquals(1, client.calls.size(), "a rate limit is never retried");

		client.calls.clear();
		LlmException paused = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertEquals(Failure.PLATFORM_LIMIT, paused.failure());
		assertTrue(paused.getMessage().contains("paused") && paused.getMessage().contains("calculation"), paused.getMessage());
		assertTrue(client.calls.isEmpty(), "while paused nothing is sent to the provider");
		assertTrue(guard.pausedSeconds() > 0);
	}

	@Test
	void a_request_refused_by_the_platform_guard_does_not_mark_the_provider_unavailable() {
		ProviderConfig openrouter = config(Source.SYSTEM, ProviderType.OPENROUTER, "recursive/flint-v1.0:free");
		select(Source.SYSTEM, openrouter, "NONE", openrouter, null);
		String scope = AiSettingsService.healthScope(Source.SYSTEM, null);
		client.on("recursive/flint-v1.0:free", r -> ok("fine"));
		gateway.generate(request);
		assertEquals(ProviderHealth.State.READY, health.get(openrouter, scope).state());

		guard.onProviderLimit(openrouter, new LlmException(Failure.RATE_LIMITED, 429, "slow down", 60_000L));
		client.calls.clear();
		LlmException paused = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertEquals(Failure.PLATFORM_LIMIT, paused.failure());
		assertTrue(client.calls.isEmpty());
		assertEquals(ProviderHealth.State.READY, health.get(openrouter, scope).state(),
				"the provider was not contacted, so its last known state must not change");
	}

	@Test
	void the_shared_provider_pause_does_not_affect_a_personal_provider() {
		ProviderConfig openrouter = config(Source.SYSTEM, ProviderType.OPENROUTER, "recursive/flint-v1.0:free");
		ProviderConfig personal = config(Source.PERSONAL, ProviderType.OPENAI_COMPATIBLE, "my-model");
		select(Source.SYSTEM, openrouter, "NONE", openrouter, null);
		client.on("recursive/flint-v1.0:free", r -> { throw new LlmException(Failure.QUOTA, 429, "daily quota", 60_000L); });
		assertThrows(LlmException.class, () -> gateway.generate(request));

		select(Source.PERSONAL, personal, "NONE", openrouter, null);
		client.on("my-model", r -> ok("personal still works"));
		assertEquals("personal still works", gateway.generate(request).response().text());
	}

	@Test
	void a_failing_personal_provider_is_never_replaced_silently() {
		ProviderConfig personal = config(Source.PERSONAL, ProviderType.LM_STUDIO, "my-model");
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.PERSONAL, personal, "NONE", system, null);
		client.on("my-model", fail(Failure.NETWORK, "connection refused"));
		client.on("sys-model", r -> ok("system answer"));

		LlmException e = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertEquals(Failure.NETWORK, e.failure());
		assertEquals(List.of("PERSONAL:my-model"), client.calls, "the system provider must not have been called");
	}

	@Test
	void with_the_system_fallback_policy_the_switch_happens_and_is_disclosed() {
		ProviderConfig personal = config(Source.PERSONAL, ProviderType.LM_STUDIO, "my-model");
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.PERSONAL, personal, "SYSTEM", system, null);
		client.on("my-model", fail(Failure.NETWORK, "connection refused"));
		client.on("sys-model", r -> ok("system answer"));

		Result result = gateway.generate(request);

		assertTrue(result.fallbackUsed());
		assertEquals(Source.SYSTEM, result.used().source());
		assertTrue(result.fallbackReason().contains("connection refused"));
		assertEquals("system answer", result.response().text());
	}

	@Test
	void an_unconfigured_personal_provider_falls_back_only_when_the_policy_allows() {
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		client.on("sys-model", r -> ok("system answer"));

		select(Source.PERSONAL, null, "NONE", system, "Your personal AI provider is not configured.");
		assertThrows(LlmException.class, () -> gateway.generate(request));

		select(Source.PERSONAL, null, "SYSTEM", system, "Your personal AI provider is not configured.");
		Result result = gateway.generate(request);
		assertTrue(result.fallbackUsed());
		assertTrue(result.fallbackReason().contains("not configured"));
	}

	@Test
	void when_both_providers_fail_the_error_names_both() {
		ProviderConfig personal = config(Source.PERSONAL, ProviderType.LM_STUDIO, "my-model");
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.PERSONAL, personal, "SYSTEM", system, null);
		client.on("my-model", fail(Failure.NETWORK, "connection refused"));
		client.on("sys-model", fail(Failure.QUOTA, "quota used up"));

		LlmException e = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertTrue(e.getMessage().contains("connection refused") && e.getMessage().contains("quota used up"), e.getMessage());
	}

	@Test
	void a_request_the_model_rejects_does_not_trigger_a_fallback() {
		ProviderConfig personal = config(Source.PERSONAL, ProviderType.LM_STUDIO, "my-model");
		ProviderConfig system = config(Source.SYSTEM, ProviderType.GEMINI, "sys-model");
		select(Source.PERSONAL, personal, "SYSTEM", system, null);
		client.on("my-model", fail(Failure.INVALID_REQUEST, "bad request"));

		assertEquals(Failure.INVALID_REQUEST, assertThrows(LlmException.class, () -> gateway.generate(request)).failure());
		assertEquals(1, client.calls.size());
	}

	@Test
	void lm_studio_without_a_model_uses_the_first_loaded_generation_model() {
		ProviderConfig lm = config(Source.SYSTEM, ProviderType.LM_STUDIO, "");
		select(Source.SYSTEM, lm, "NONE", lm, null);
		client.on("loaded-model", r -> ok("from loaded"));

		assertEquals("from loaded", gateway.generate(request).response().text());
		assertEquals(List.of("SYSTEM:loaded-model"), client.calls);
	}

	@Test
	void lm_studio_with_nothing_loaded_says_so() {
		ProviderConfig lm = config(Source.SYSTEM, ProviderType.LM_STUDIO, "");
		select(Source.SYSTEM, lm, "NONE", lm, null);
		client.models = List.of(new ModelInfo("embed-x", "embed-x", false));

		LlmException e = assertThrows(LlmException.class, () -> gateway.generate(request));
		assertEquals(Failure.MODEL_UNAVAILABLE, e.failure());
		assertTrue(client.calls.isEmpty(), "no generation request may be sent without a model");
	}

	@Test
	void a_base_url_that_is_not_allowed_is_blocked_before_any_call() {
		ProviderConfig bad = new ProviderConfig(Source.PERSONAL, ProviderType.OPENAI_COMPATIBLE, Protocol.OPENAI_CHAT_COMPLETIONS,
				"https://169.254.169.254/v1", "k", "m", Duration.ofSeconds(5));
		select(Source.PERSONAL, bad, "NONE", null, null);
		client.on("m", r -> ok("must not be reached"));

		assertEquals(Failure.BLOCKED_URL, assertThrows(LlmException.class, () -> gateway.generate(request)).failure());
		assertTrue(client.calls.isEmpty());
	}
}
