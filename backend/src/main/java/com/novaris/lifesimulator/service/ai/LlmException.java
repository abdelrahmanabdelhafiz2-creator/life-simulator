package com.novaris.lifesimulator.service.ai;

/**
 * A provider call failed. {@link #getMessage()} is safe to show to a user: it never contains an API key or the full
 * provider response.
 */
public class LlmException extends RuntimeException {

	public enum Failure {
		/** No provider, model or required key has been configured. */
		NOT_CONFIGURED,
		/** The provider rejected the credentials. */
		AUTH,
		/** Too many requests in a short time; retrying later usually works. */
		RATE_LIMITED,
		/** The account's quota (for example the free tier) is used up. */
		QUOTA,
		/** The model does not exist, is not loaded or is retired. */
		MODEL_UNAVAILABLE,
		TIMEOUT,
		/** The provider could not be reached. */
		NETWORK,
		/** The provider answered, but not in a usable form (empty, blocked, malformed). */
		BAD_RESPONSE,
		/** The provider is reachable but failed (HTTP 5xx). */
		PROVIDER_ERROR,
		/** The configured base URL is not allowed (SSRF protection). */
		BLOCKED_URL,
		/** The request itself was rejected as invalid by the provider. */
		INVALID_REQUEST,
		/** The account used up its own per-minute budget of AI requests. Nothing was sent to any provider. */
		LOCAL_LIMIT,
		/** The platform's shared provider is at its protective limit (concurrency, per-minute or daily budget, or a cool-down). Nothing was sent. */
		PLATFORM_LIMIT
	}

	private final Failure failure;
	private final Integer httpStatus;
	private final Long retryAfterMillis;

	public LlmException(Failure failure, String message) {
		this(failure, null, message, null);
	}

	public LlmException(Failure failure, Integer httpStatus, String message) {
		this(failure, httpStatus, message, null);
	}

	public LlmException(Failure failure, Integer httpStatus, String message, Long retryAfterMillis) {
		super(message);
		this.failure = failure;
		this.httpStatus = httpStatus;
		this.retryAfterMillis = retryAfterMillis;
	}

	public Failure failure() { return failure; }
	public Integer httpStatus() { return httpStatus; }

	/** How long the provider asked the caller to wait (from Retry-After or its reset time), when it said so. */
	public Long retryAfterMillis() { return retryAfterMillis; }

	/** Whether switching to another provider or trying later can plausibly help (used by the fallback policy). */
	public boolean isAvailabilityFailure() {
		return switch (failure) {
			case RATE_LIMITED, QUOTA, MODEL_UNAVAILABLE, TIMEOUT, NETWORK, PROVIDER_ERROR, AUTH, NOT_CONFIGURED, PLATFORM_LIMIT -> true;
			default -> false;
		};
	}
}
