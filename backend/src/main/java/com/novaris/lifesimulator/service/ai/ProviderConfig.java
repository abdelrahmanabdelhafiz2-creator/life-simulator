package com.novaris.lifesimulator.service.ai;

import java.time.Duration;

/**
 * A fully resolved provider: where to call, how to authenticate and which model to use. Holds the plain API key in
 * memory only for the duration of a call; {@link #toString()} never prints it.
 */
public record ProviderConfig(
		Source source,
		ProviderType type,
		Protocol protocol,
		String baseUrl,
		String apiKey,
		String model,
		Duration timeout) {

	public enum Source { SYSTEM, PERSONAL }

	public boolean hasApiKey() {
		return apiKey != null && !apiKey.isBlank();
	}

	public boolean hasModel() {
		return model != null && !model.isBlank();
	}

	/** Short label safe for logs and UI, for example "SYSTEM:GEMINI:gemini-flash-latest". */
	public String label() {
		return source + ":" + type + ":" + (hasModel() ? model : "(no model)");
	}

	@Override
	public String toString() {
		return "ProviderConfig[" + label() + ", baseUrl=" + baseUrl + ", apiKey=" + (hasApiKey() ? "***" : "none") + "]";
	}
}
