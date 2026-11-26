package com.novaris.lifesimulator.dto.assistant;

public record AssistantStatusResponse(
		boolean providerConfigured,
		String providerName,
		String model,
		boolean deterministicEngineActive,
		String message) {
}

