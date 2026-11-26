package com.novaris.lifesimulator.service.ai;

import java.math.BigDecimal;
import java.util.List;

/** One adapter per wire {@link Protocol}. Adapters never log or return credentials. */
public interface LlmClient {

	Protocol protocol();

	/** Sends one non-streaming generation request. Throws {@link LlmException} on any failure. */
	LlmResponse generate(ProviderConfig config, LlmRequest request);

	/** Lists the models the provider reports. Throws {@link LlmException} on any failure. */
	List<ModelInfo> listModels(ProviderConfig config);

	record LlmMessage(String role, String content) {
		public static LlmMessage user(String content) { return new LlmMessage("user", content); }
		public static LlmMessage assistant(String content) { return new LlmMessage("assistant", content); }
	}

	/**
	 * @param jsonOutput the caller expects a single JSON document; adapters use the provider's JSON mode where it
	 *                   exists and otherwise rely on the prompt
	 */
	record LlmRequest(String systemPrompt, List<LlmMessage> messages, boolean jsonOutput, BigDecimal temperature,
			Integer maxOutputTokens) {
		public LlmRequest {
			messages = messages == null ? List.of() : List.copyOf(messages);
			temperature = temperature == null ? new BigDecimal("0.2") : temperature;
		}
	}

	record LlmResponse(String text, String model, Integer promptTokens, Integer completionTokens, long latencyMillis) {
	}

	record ModelInfo(String id, String displayName, boolean supportsGeneration) {
	}
}
