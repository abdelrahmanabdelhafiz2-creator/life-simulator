package com.novaris.lifesimulator.service.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SyncView;
import com.novaris.lifesimulator.service.agent.ExtractionParser.ParsedExtraction;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmResponse;
import com.novaris.lifesimulator.service.ai.LlmException;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.OpenAiCompatibleClient;
import com.novaris.lifesimulator.service.ai.Protocol;
import com.novaris.lifesimulator.service.ai.ProviderConfig;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;
import com.novaris.lifesimulator.service.ai.ProviderType;
import com.novaris.lifesimulator.service.decision.ProposedChange;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * <b>Real</b> provider test: sends a handful of requests to OpenRouter with the platform's fixed free model and the
 * application's own prompts, parser and grounding rules. It runs only when {@code LIFESIMULATOR_LIVE_OPENROUTER=1} and
 * {@code OPENROUTER_API_KEY} are set (the free tier allows 50 requests a day, so it must be switched on on purpose), and it
 * is <i>skipped, never passed</i>, when OpenRouter rate limits, is out of quota or is overloaded, because then nothing can be
 * proven either way. At most four requests are made, two of them with credentials or a model that OpenRouter refuses.
 * The key never appears in output.
 */
class OpenRouterLiveIntegrationTests {

	private final OpenAiCompatibleClient client = new OpenAiCompatibleClient();
	private final AgentTestKit kit = new AgentTestKit();

	private static String key() {
		assumeTrue("1".equals(System.getenv("LIFESIMULATOR_LIVE_OPENROUTER")), "LIFESIMULATOR_LIVE_OPENROUTER=1 is not set: live OpenRouter test not executed");
		String key = System.getenv("OPENROUTER_API_KEY");
		assumeTrue(key != null && !key.isBlank(), "OPENROUTER_API_KEY is not set: live OpenRouter test not executed");
		return key;
	}

	private static String model() {
		String model = System.getenv("OPENROUTER_MODEL");
		return model == null || model.isBlank() ? AiProperties.DEFAULT_OPENROUTER_MODEL : model.trim();
	}

	private static String baseUrl() {
		String url = System.getenv("OPENROUTER_BASE_URL");
		return url == null || url.isBlank() ? ProviderType.OPENROUTER.defaultBaseUrl() : url.trim();
	}

	private static ProviderConfig config(String key, String model) {
		return new ProviderConfig(Source.SYSTEM, ProviderType.OPENROUTER, Protocol.OPENAI_CHAT_COMPLETIONS, baseUrl(), key, model, Duration.ofSeconds(120));
	}

	/** A limitation of the provider at this moment is not a failure of the application: the test is skipped with the reason. */
	private static void skipIfExternal(LlmException e) {
		boolean external = List.of(Failure.RATE_LIMITED, Failure.QUOTA, Failure.PROVIDER_ERROR, Failure.TIMEOUT, Failure.NETWORK, Failure.BAD_RESPONSE)
				.contains(e.failure());
		assumeTrue(!external, "OpenRouter unavailable (" + e.failure() + ": " + e.getMessage() + "): live test blocked by an external limitation");
	}

	private static SnapshotView emptySheet() {
		return new SnapshotView(UUID.randomUUID(), UUID.randomUUID(), 0, null, null, null, List.of(), List.of(), List.of(), List.of(), new SyncView(0, 0, 0, List.of()),
				null, List.of(), false, null);
	}

	private String systemPrompt(MasterPromptManager.Task task, Map<String, Object> context) {
		return kit.prompts.systemPrompt(task, DomainConfiguration.INDIVIDUAL, AgentJson.write(context));
	}

	@Test
	void the_fixed_free_model_answers_the_savings_example_in_one_coordinated_turn_that_the_real_parser_and_grounding_accept() {
		String key = key();
		String said = "I want to save 20,000 EGP within ten months. My monthly income is 15,000 EGP, and my monthly expenses are 9,000 EGP.";
		Map<String, Object> context = new LinkedHashMap<>(DecisionPromptContext.turnContext(emptySheet(), DomainConfiguration.INDIVIDUAL, LocalDate.now(), said,
				List.of(), List.of(), 0));
		LlmResponse response;
		try {
			response = client.generate(config(key, model()), new LlmRequest(systemPrompt(MasterPromptManager.Task.TURN, context),
					List.of(LlmMessage.user(said)), true, new BigDecimal("0.2"), null));
		}
		catch (LlmException e) {
			skipIfExternal(e);
			throw e;
		}
		assertEquals(model(), response.model(), "the provider answered with exactly the configured model, not a substitute");
		assertFalse(response.text().contains(key));
		ExtractionParser.ParsedTurn turn = new ExtractionParser().parseTurn(response.text());
		assertFalse(turn.chatResponse().isBlank());
		ExtractionService service = new ExtractionService(null, null, null, null, new ExtractionParser(), null, null, java.time.Clock.systemUTC(),
				org.mockito.Mockito.mock(PlatformTransactionManager.class));
		List<String> rejected = new ArrayList<>();
		List<ProposedChange> changes = service.convert(turn.extraction(), List.of(said), DomainConfiguration.INDIVIDUAL, rejected);
		Map<String, BigDecimal> byField = new LinkedHashMap<>();
		changes.forEach(c -> byField.put(c.field(), c.value() == null ? null : c.value().number()));
		assertEquals(0, new BigDecimal("20000").compareTo(byField.get("SAVINGS_TARGET")), "target: " + response.text() + " / rejected " + rejected);
		assertEquals(0, new BigDecimal("10").compareTo(byField.get("HORIZON_MONTHS")), "horizon: " + response.text());
		assertEquals(0, new BigDecimal("15000").compareTo(byField.get("MONTHLY_INFLOW")), "income: " + response.text());
		assertEquals(0, new BigDecimal("9000").compareTo(byField.get("MONTHLY_OUTFLOW")), "expenses: " + response.text());
		assertFalse(byField.containsKey("OPENING_BALANCE"), "current savings were never stated and must not be invented: " + response.text());
		assertEquals("EGP", ExtractionService.groundedCurrency(turn.extraction().currency(), said, rejected));
	}

	@Test
	void the_fixed_free_model_extracts_what_the_user_said_in_a_form_the_real_parser_and_grounding_rules_accept() {
		String key = key();
		String said = "I earn 3200 a month and I spend about 1800 on living costs.";
		Map<String, Object> context = new LinkedHashMap<>(DecisionPromptContext.extractionContext(emptySheet(), DomainConfiguration.INDIVIDUAL, LocalDate.now()));
		LlmResponse response;
		try {
			response = client.generate(config(key, model()), new LlmRequest(systemPrompt(MasterPromptManager.Task.EXTRACTION, context),
					List.of(LlmMessage.user(said)), true, new BigDecimal("0.1"), null));
		}
		catch (LlmException e) {
			skipIfExternal(e);
			throw e;
		}

		ParsedExtraction parsed = new ExtractionParser().parse(response.text());
		ExtractionService service = new ExtractionService(null, null, null, null, new ExtractionParser(), null, null, java.time.Clock.systemUTC(),
				org.mockito.Mockito.mock(PlatformTransactionManager.class));
		List<String> rejected = new ArrayList<>();
		List<ProposedChange> changes = service.convert(parsed, List.of(said), DomainConfiguration.INDIVIDUAL, rejected);

		BigDecimal inflow = null;
		BigDecimal outflow = null;
		for (ProposedChange c : changes) {
			if ("MONTHLY_INFLOW".equals(c.field())) inflow = c.value().number();
			if ("MONTHLY_OUTFLOW".equals(c.field())) outflow = c.value().number();
			assertTrue(c.value() == null || c.value().number() == null || c.value().number().compareTo(new BigDecimal("3200")) == 0
					|| c.value().number().compareTo(new BigDecimal("1800")) == 0, "the model produced a figure the user did not state: " + c);
		}
		assertNotNull(inflow, "income was not extracted: " + response.text() + " / rejected " + rejected);
		assertNotNull(outflow, "expenses were not extracted: " + response.text() + " / rejected " + rejected);
		assertEquals(0, new BigDecimal("3200").compareTo(inflow));
		assertEquals(0, new BigDecimal("1800").compareTo(outflow));
		assertTrue(rejected.isEmpty(), "nothing the model proposed should have needed refusing for this plain statement: " + rejected);
	}

	@Test
	void an_invalid_key_is_reported_as_an_authentication_failure() {
		key(); // only the gate: this request deliberately uses a key that does not exist
		LlmException e = assertThrows(LlmException.class, () -> client.generate(config("sk-or-v1-" + "0".repeat(64), model()),
				new LlmRequest("Reply OK.", List.of(LlmMessage.user("hi")), false, null, 16)));
		skipIfExternalOtherThanAuth(e);
		assertEquals(Failure.AUTH, e.failure(), e.getMessage());
		assertFalse(e.getMessage().contains("sk-or-v1-0000"));
	}

	@Test
	void a_model_that_does_not_exist_is_reported_and_never_replaced_by_another() {
		String key = key();
		LlmException e = assertThrows(LlmException.class, () -> client.generate(config(key, "nonexistent-vendor/no-such-model-v9"),
				new LlmRequest("Reply OK.", List.of(LlmMessage.user("hi")), false, null, 16)));
		skipIfExternalOtherThanAuth(e);
		assertEquals(Failure.MODEL_UNAVAILABLE, e.failure(), e.getMessage());
	}

	private static void skipIfExternalOtherThanAuth(LlmException e) {
		if (e.failure() != Failure.AUTH && e.failure() != Failure.MODEL_UNAVAILABLE) {
			skipIfExternal(e);
		}
	}
}
