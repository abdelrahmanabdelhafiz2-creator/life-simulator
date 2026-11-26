package com.novaris.lifesimulator.service.ai;

import org.springframework.http.HttpStatus;

import com.novaris.lifesimulator.exception.ApiException;

/** Maps a provider failure to an API error the user can act on. The message never contains credentials. */
public final class LlmErrors {

	private LlmErrors() {
	}

	public static ApiException toApi(LlmException e) {
		return switch (e.failure()) {
			case NOT_CONFIGURED -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_NOT_CONFIGURED", e.getMessage());
			case AUTH -> new ApiException(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_AUTH_FAILED", e.getMessage());
			case RATE_LIMITED -> new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_RATE_LIMITED", e.getMessage());
			case QUOTA -> new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_QUOTA_EXCEEDED", e.getMessage());
			case MODEL_UNAVAILABLE -> new ApiException(HttpStatus.BAD_GATEWAY, "AI_MODEL_UNAVAILABLE", e.getMessage());
			case TIMEOUT -> new ApiException(HttpStatus.GATEWAY_TIMEOUT, "AI_TIMEOUT", e.getMessage());
			case NETWORK -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNREACHABLE", e.getMessage());
			case BAD_RESPONSE -> new ApiException(HttpStatus.BAD_GATEWAY, "AI_BAD_RESPONSE", e.getMessage());
			case PROVIDER_ERROR -> new ApiException(HttpStatus.BAD_GATEWAY, "AI_PROVIDER_ERROR", e.getMessage());
			case BLOCKED_URL -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PROVIDER_URL", e.getMessage());
			case INVALID_REQUEST -> new ApiException(HttpStatus.BAD_GATEWAY, "AI_REQUEST_REJECTED", e.getMessage());
			case LOCAL_LIMIT -> new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_USAGE_LIMIT", e.getMessage());
			case PLATFORM_LIMIT -> new ApiException(HttpStatus.TOO_MANY_REQUESTS, "AI_PLATFORM_BUSY", e.getMessage());
		};
	}
}
