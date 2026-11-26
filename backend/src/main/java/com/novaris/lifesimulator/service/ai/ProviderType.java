package com.novaris.lifesimulator.service.ai;

import java.util.Locale;

/**
 * The kinds of model provider Life Simulator can talk to. A type fixes the wire {@link Protocol} and the standard
 * base URL. New providers (for example Groq, which speaks the OpenAI chat-completions protocol) are added here and,
 * only when they use a different wire format, with a new {@link LlmClient}.
 *
 * <p>{@link #OPENROUTER} speaks the OpenAI chat-completions protocol but is a type of its own so that its specifics
 * (attribution headers, its error bodies, the fixed-model rule of the system provider, quota protection) are applied
 * only where they belong.
 */
public enum ProviderType {

	GEMINI(Protocol.GEMINI_GENERATE_CONTENT, "https://generativelanguage.googleapis.com/v1beta", true),
	LM_STUDIO(Protocol.OPENAI_CHAT_COMPLETIONS, "http://localhost:1234/v1", false),
	OPENAI_COMPATIBLE(Protocol.OPENAI_CHAT_COMPLETIONS, "https://api.openai.com/v1", true),
	OPENROUTER(Protocol.OPENAI_CHAT_COMPLETIONS, "https://openrouter.ai/api/v1", true);

	private final Protocol protocol;
	private final String defaultBaseUrl;
	private final boolean requiresApiKey;

	ProviderType(Protocol protocol, String defaultBaseUrl, boolean requiresApiKey) {
		this.protocol = protocol;
		this.defaultBaseUrl = defaultBaseUrl;
		this.requiresApiKey = requiresApiKey;
	}

	public Protocol protocol() { return protocol; }
	public String defaultBaseUrl() { return defaultBaseUrl; }
	public boolean requiresApiKey() { return requiresApiKey; }

	/** Parses a stored or submitted value; accepts "gemini", "lm-studio", "LM_STUDIO", "openrouter" and so on. */
	public static ProviderType parse(String value) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Provider type is required.");
		}
		String normalized = value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
		if (normalized.equals("OPENAI")) {
			normalized = "OPENAI_COMPATIBLE";
		}
		return ProviderType.valueOf(normalized);
	}
}
