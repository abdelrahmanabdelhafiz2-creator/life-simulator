package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.repository.AiSystemSettingsRepository;
import com.novaris.lifesimulator.repository.AiUserProviderSettingsRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.ai.AiSettingsService.Selection;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

/**
 * Which system provider the environment selects. The operator's settings are never turned into another provider by
 * accident: a mistyped provider name is "not configured", not Gemini. (No database: the repositories are mocks.)
 */
class AiSettingsServiceEnvironmentTests {

	private AiProperties properties;
	private AiSettingsService service;
	private final UUID userId = UUID.randomUUID();

	@BeforeEach
	void setUp() {
		properties = new AiProperties();
		AiSystemSettingsRepository system = mock(AiSystemSettingsRepository.class);
		when(system.findById(any())).thenReturn(Optional.empty());
		AiUserProviderSettingsRepository personal = mock(AiUserProviderSettingsRepository.class);
		when(personal.findById(any())).thenReturn(Optional.empty());
		SecretCipher cipher = mock(SecretCipher.class);
		service = new AiSettingsService(properties, system, personal, cipher, new BaseUrlValidator(properties),
				mock(CurrentUserService.class), new ProviderHealth(), new AiUsageLimiter(properties, java.time.Clock.systemUTC()), List.<LlmClient>of());
	}

	@Test
	void an_openrouter_key_with_no_other_choice_selects_openrouter_with_the_fixed_model() {
		properties.setProvider("");
		properties.setOpenrouterApiKey("test-openrouter-key-not-real");

		ProviderConfig config = service.systemConfig().orElseThrow();

		assertEquals(ProviderType.OPENROUTER, config.type());
		assertEquals("nvidia/nemotron-3.5-lightning:free", config.model());
		assertEquals("https://openrouter.ai/api/v1", config.baseUrl());
	}

	@Test
	void the_slow_fixed_model_gets_its_own_longer_timeout_and_other_providers_keep_the_general_one() {
		properties.setOpenrouterApiKey("test-openrouter-key-not-real");
		assertEquals(java.time.Duration.ofSeconds(600), service.systemConfig().orElseThrow().timeout(),
				"the slow reasoning model gets 10 minutes: answers run in background tasks, so a long limit never holds a browser connection");

		properties.setOpenrouterTimeoutSeconds(90);
		assertEquals(java.time.Duration.ofSeconds(90), service.systemConfig().orElseThrow().timeout());
		properties.setOpenrouterTimeoutSeconds(100_000);
		assertEquals(java.time.Duration.ofSeconds(900), service.systemConfig().orElseThrow().timeout(), "capped like every other timeout (900 s)");

		properties.setProvider("gemini");
		properties.setGeminiApiKey("test-gemini-key-not-real");
		assertEquals(java.time.Duration.ofSeconds(60), service.systemConfig().orElseThrow().timeout());
	}

	@Test
	void a_mistyped_provider_name_is_not_configured_and_never_becomes_gemini() {
		properties.setProvider("openruter"); // a typo
		properties.setOpenrouterApiKey("test-openrouter-key-not-real");
		properties.setGeminiApiKey("test-gemini-key-not-real");

		assertTrue(service.systemConfig().isEmpty(), "nothing may be selected in place of the mistyped provider");
		Selection selection = service.selection(userId);
		assertEquals(Source.SYSTEM, selection.source());
		assertEquals(null, selection.config());
		assertTrue(selection.problem().contains("LIFESIMULATOR_AI_PROVIDER"), selection.problem());
		assertTrue(selection.problem().contains("No other provider is used"), selection.problem());
		assertFalse(selection.problem().contains("openruter"), "the message names the setting, not what was typed");
		assertEquals(null, selection.system());
	}

	@Test
	void the_start_up_summary_reports_the_problem_without_a_key() {
		properties.setProvider("opnrouter");
		properties.setGeminiApiKey("test-gemini-key-not-real");

		String summary = service.systemSummaryForLog();

		assertTrue(summary.contains("usable=false"), summary);
		assertTrue(summary.contains("LIFESIMULATOR_AI_PROVIDER"), summary);
		assertFalse(summary.contains("test-gemini-key-not-real"), summary);
	}

	@Test
	void a_valid_name_in_any_spelling_still_works() {
		properties.setOpenrouterApiKey("test-openrouter-key-not-real");
		for (String name : List.of("OPENROUTER", "openrouter", " OpenRouter ")) {
			properties.setProvider(name);
			assertEquals(ProviderType.OPENROUTER, service.systemConfig().orElseThrow().type(), name);
		}
	}
}
