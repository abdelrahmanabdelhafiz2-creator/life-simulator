package com.novaris.lifesimulator.service.ai;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.ai.AiSettingsService.Selection;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmResponse;
import com.novaris.lifesimulator.service.ai.LlmClient.ModelInfo;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

/**
 * The single entry point through which the Agent reaches a language model (the "provider resolver" of the
 * architecture). It picks the provider for the signed-in account, calls it with bounded retries for transient
 * failures, and applies the account's fallback policy.
 *
 * <p>Honesty rules: the result always says which provider and model actually answered; a fallback to the system
 * provider happens only when the account chose that policy and is always reported in {@link Result#fallbackUsed()};
 * when nothing answers, the caller gets an {@link LlmException} instead of a made-up answer.
 *
 * <p>Deliberately not transactional: a call can take tens of seconds and must not hold a database connection.
 */
@Service
public class AiGateway {

	private static final Logger log = LoggerFactory.getLogger(AiGateway.class);

	/** @param fallbackReason why the personal provider was not used, when {@code fallbackUsed} */
	public record Result(LlmResponse response, ProviderConfig used, boolean fallbackUsed, String fallbackReason) {
		public String providerLabel() {
			return used.type() + " / " + used.model() + " (" + (used.source() == Source.PERSONAL ? "personal" : "system") + ")";
		}
	}

	private final AiSettingsService settings;
	private final BaseUrlValidator urlValidator;
	private final ProviderHealth health;
	private final AiProperties properties;
	private final CurrentUserService currentUser;
	private final AiUsageLimiter limiter;
	private final PlatformAiGuard guard;

	public AiGateway(AiSettingsService settings, BaseUrlValidator urlValidator, ProviderHealth health,
			AiProperties properties, CurrentUserService currentUser, AiUsageLimiter limiter, PlatformAiGuard guard) {
		this.settings = settings;
		this.urlValidator = urlValidator;
		this.health = health;
		this.properties = properties;
		this.currentUser = currentUser;
		this.limiter = limiter;
		this.guard = guard;
	}

	public Result generate(LlmRequest request) {
		return generate(currentUser.requireUserId(), request);
	}

	public Result generate(UUID userId, LlmRequest request) {
		// One request from the account's per-minute budget, taken before any provider is chosen or contacted.
		limiter.acquire(userId);
		Selection selection = settings.selection(userId);
		boolean mayFallBack = selection.source() == Source.PERSONAL && "SYSTEM".equals(selection.fallbackPolicy())
				&& selection.system() != null;
		if (selection.config() == null) {
			if (mayFallBack) {
				return callSystemAsFallback(userId, request, selection.problem());
			}
			throw new LlmException(Failure.NOT_CONFIGURED, selection.problem());
		}
		try {
			LlmResponse response = call(selection.config(), AiSettingsService.healthScope(selection.source(), userId), request);
			return new Result(response, selection.config(), false, null);
		}
		catch (LlmException primary) {
			if (mayFallBack && primary.isAvailabilityFailure()) {
				return callSystemAsFallback(userId, request, primary.getMessage());
			}
			throw primary;
		}
	}

	private Result callSystemAsFallback(UUID userId, LlmRequest request, String reason) {
		Selection selection = settings.selection(userId);
		ProviderConfig system = selection.system();
		log.info("ai_fallback_to_system userId={} reason={}", userId, reason);
		try {
			LlmResponse response = call(system, AiSettingsService.healthScope(Source.SYSTEM, null), request);
			return new Result(response, system, true, "Your personal AI provider was not used: " + reason);
		}
		catch (LlmException fallbackFailure) {
			throw new LlmException(fallbackFailure.failure(),
					"Your personal AI provider failed (" + reason + ") and the system provider failed too ("
							+ fallbackFailure.getMessage() + ").");
		}
	}

	private LlmResponse call(ProviderConfig config, String scope, LlmRequest request) {
		LlmException last = null;
		try {
			urlValidator.validate(config.baseUrl());
			LlmClient client = settings.clientFor(config);
			ProviderConfig effective = withResolvedModel(client, config);
			int attempts = 1 + properties.getRetryAttempts();
			for (int attempt = 1; attempt <= attempts; attempt++) {
				try (PlatformAiGuard.Permit permit = guard.acquire(config)) {
					LlmResponse response = client.generate(effective, request);
					health.markReady(config, scope);
					if (PlatformAiGuard.guards(config) && response.model() != null && !response.model().equals(config.model())) {
						log.warn("ai_model_mismatch configured={} reported={}", config.model(), response.model());
					}
					log.info("ai_call ok provider={} latencyMs={} promptTokens={} completionTokens={} attempt={}",
							effective.label(), response.latencyMillis(), response.promptTokens(), response.completionTokens(), attempt);
					return response;
				}
				catch (LlmException e) {
					last = e;
					guard.onProviderLimit(config, e);
					// Only a server-side failure is retried. A rate limit or a used-up quota is never retried: that burns quota
					// and the provider has just said to wait.
					boolean transientFailure = e.failure() == Failure.PROVIDER_ERROR;
					log.warn("ai_call failed provider={} failure={} attempt={}/{}", effective.label(), e.failure(), attempt, attempts);
					if (!transientFailure || attempt == attempts) {
						throw e;
					}
					pause(properties.getRetryBackoffMillis() * attempt);
				}
			}
			throw last;
		}
		catch (LlmException e) {
			// A request refused by the platform guard never reached the provider, so it says nothing about the provider's health.
			// (The 429 or 402 that started a pause was recorded when it happened.)
			if (e.failure() != Failure.PLATFORM_LIMIT) {
				health.markFailed(config, scope, e);
			}
			throw e;
		}
	}

	/** LM Studio serves whatever is loaded: when no model is named, use the first loaded generation model. */
	private ProviderConfig withResolvedModel(LlmClient client, ProviderConfig config) {
		if (config.hasModel() || config.type() != ProviderType.LM_STUDIO) {
			return config;
		}
		for (ModelInfo model : client.listModels(config)) {
			if (model.supportsGeneration()) {
				return new ProviderConfig(config.source(), config.type(), config.protocol(), config.baseUrl(),
						config.apiKey(), model.id(), config.timeout());
			}
		}
		throw new LlmException(Failure.MODEL_UNAVAILABLE,
				"LM Studio is reachable but no model is loaded. Load a model in LM Studio or choose one in the settings.");
	}

	private static void pause(long millis) {
		if (millis <= 0) {
			return;
		}
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new LlmException(Failure.NETWORK, "The request was interrupted.");
		}
	}
}
