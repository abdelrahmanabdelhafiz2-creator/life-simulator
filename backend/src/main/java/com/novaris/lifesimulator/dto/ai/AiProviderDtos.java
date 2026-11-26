package com.novaris.lifesimulator.dto.ai;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request and response shapes of {@code /api/v1/ai}. API keys are write-only: they appear in requests and never in
 * any response (responses carry only {@code apiKeySet}).
 */
public final class AiProviderDtos {

	private AiProviderDtos() {
	}

	/** What the signed-in user is using right now, and what is known about its availability. */
	public record Selected(String source, String providerType, String protocol, String model, String state, String message) {
	}

	public record StatusResponse(
			Selected selected,
			String fallbackPolicy,
			boolean systemAvailable,
			boolean personalConfigured,
			boolean secretStorageAvailable,
			boolean canEditSystem,
			String message) {
	}

	/** Administrators additionally see {@code baseUrl}, {@code timeoutSeconds} and {@code apiKeySet}. */
	public record SystemProviderResponse(
			boolean canEdit,
			String managedBy,
			boolean configured,
			String providerType,
			String protocol,
			String model,
			String state,
			String message,
			String baseUrl,
			Integer timeoutSeconds,
			Boolean apiKeySet,
			boolean secretStorageAvailable) {
	}

	public record SystemProviderRequest(
			@NotBlank @Size(max = 24) String providerType,
			@Size(max = 500) String baseUrl,
			@Size(max = 200) String model,
			@Size(max = 500) String apiKey,
			Boolean clearApiKey,
			@Min(1) @Max(300) Integer timeoutSeconds) {

		@Override
		public String toString() {
			return "SystemProviderRequest[providerType=" + providerType + ", apiKey=***]";
		}
	}

	public record PersonalProviderResponse(
			String providerMode,
			String fallbackPolicy,
			boolean configured,
			String providerType,
			String protocol,
			String baseUrl,
			String model,
			boolean apiKeySet,
			int timeoutSeconds,
			String state,
			String message,
			boolean secretStorageAvailable) {
	}

	/**
	 * {@code apiKey} null keeps the stored key; a value replaces it; {@code clearApiKey=true} removes it.
	 */
	public record PersonalProviderRequest(
			@NotBlank @Size(max = 16) String providerMode,
			@Size(max = 16) String fallbackPolicy,
			@Size(max = 24) String providerType,
			@Size(max = 500) String baseUrl,
			@Size(max = 200) String model,
			@Size(max = 500) String apiKey,
			Boolean clearApiKey,
			@Min(1) @Max(300) Integer timeoutSeconds) {

		@Override
		public String toString() {
			return "PersonalProviderRequest[providerMode=" + providerMode + ", providerType=" + providerType + ", apiKey=***]";
		}
	}

	/** A draft to test or to list models for. Blank fields fall back to what is saved. Nothing is stored. */
	public record ProviderDraftRequest(
			@Size(max = 24) String providerType,
			@Size(max = 500) String baseUrl,
			@Size(max = 200) String model,
			@Size(max = 500) String apiKey,
			@Min(1) @Max(300) Integer timeoutSeconds) {

		@Override
		public String toString() {
			return "ProviderDraftRequest[providerType=" + providerType + ", apiKey=***]";
		}
	}

	public record ModelOption(String id, String displayName, boolean supportsGeneration) {
	}

	public record ProviderTestResponse(
			boolean ok,
			String state,
			String message,
			String providerType,
			String model,
			Long latencyMillis,
			List<ModelOption> models) {
	}

	public record ModelListResponse(boolean ok, String message, List<ModelOption> models) {
	}
}
