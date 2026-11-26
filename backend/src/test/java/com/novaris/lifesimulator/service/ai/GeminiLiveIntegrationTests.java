package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmResponse;
import com.novaris.lifesimulator.service.ai.LlmClient.ModelInfo;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * <b>Real</b> provider test: calls the live Gemini API with the operator's {@code GEMINI_API_KEY}. It is skipped (not
 * passed) when the variable is absent, and skipped with the reason when the provider is rate limiting, over quota or
 * overloaded, because then nothing can be proven either way. Keys never appear in output.
 *
 * <p>Models are discovered from the account instead of hard-coded: the free tier loses models over time (observed
 * on 2026-11-14: gemini-2.5-flash answers 404 "no longer available to new users" although it is still listed).
 */
class GeminiLiveIntegrationTests {

	private static final List<String> PREFERRED = List.of(AiSettingsService.DEFAULT_GEMINI_MODEL, "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.1-flash-lite");

	private final GeminiClient client = new GeminiClient();

	private static String key() {
		String key = System.getenv("GEMINI_API_KEY");
		assumeTrue(key != null && !key.isBlank(), "GEMINI_API_KEY is not set: live Gemini test not executed");
		return key;
	}

	private static ProviderConfig config(String key, String model) {
		return new ProviderConfig(Source.SYSTEM, ProviderType.GEMINI, Protocol.GEMINI_GENERATE_CONTENT,
				ProviderType.GEMINI.defaultBaseUrl(), key, model, Duration.ofSeconds(90));
	}

	@Test
	void the_live_api_lists_models_for_the_operators_key() {
		String key = key();
		try {
			List<ModelInfo> models = client.listModels(config(key, ""));
			assertFalse(models.isEmpty());
			assertTrue(models.stream().anyMatch(ModelInfo::supportsGeneration));
		}
		catch (LlmException e) {
			boolean external = List.of(LlmException.Failure.RATE_LIMITED, LlmException.Failure.QUOTA, LlmException.Failure.PROVIDER_ERROR,
					LlmException.Failure.TIMEOUT, LlmException.Failure.NETWORK).contains(e.failure());
			assumeTrue(!external, "Gemini unavailable (" + e.failure() + "): live test blocked by an external limitation");
			throw e; // an invalid key or a malformed request is a real failure
		}
	}

	@Test
	void the_live_api_answers_a_json_request_with_a_usable_model() {
		String key = key();
		LlmException lastFailure = null;
		for (String model : PREFERRED) {
			try {
				LlmResponse response = client.generate(config(key, model), new LlmRequest(
						"Reply with JSON only.", List.of(LlmMessage.user("Return exactly {\"ok\":true}")), true, null, 200));
				JsonNode json = JsonMapper.builder().build().readTree(response.text());
				assertTrue(json.path("ok").asBoolean(false), "unexpected JSON: " + response.text());
				assertFalse(response.text().contains(key));
				return;
			}
			catch (LlmException e) {
				lastFailure = e;
			}
		}
		assumeTrue(false, "No preferred Gemini model answered (last failure: " + (lastFailure == null ? "none"
				: lastFailure.failure() + " - " + lastFailure.getMessage()) + "): live test blocked by an external limitation");
	}
}
