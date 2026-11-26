package com.novaris.lifesimulator.service.ai;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/**
 * Shared, credential-safe HTTP plumbing for the provider adapters: no redirects (so a validated URL cannot bounce to
 * an internal one), hard timeouts, and a single mapping from HTTP/transport problems to {@link LlmException}.
 */
final class LlmHttp {

	static final JsonMapper JSON = JsonMapper.builder().build();

	/** Never wait longer than this on a provider's own "try again at" hint when deriving a cool-down. */
	static final long MAX_RETRY_AFTER_MILLIS = 26L * 60 * 60 * 1000;

	private static final HttpClient CLIENT = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NEVER)
			.connectTimeout(Duration.ofSeconds(10))
			.build();

	private LlmHttp() {
	}

	record Reply(int status, String body, Map<String, String> headers) {
		Reply(int status, String body) {
			this(status, body, Map.of());
		}
	}

	static JsonNode postJson(URI uri, String bodyJson, Duration timeout, String authHeaderName, String authHeaderValue,
			String secret) {
		return postJson(uri, bodyJson, timeout, authHeaderName, authHeaderValue, secret, Map.of());
	}

	/** {@code extraHeaders} carry only non-secret attribution headers (for example X-Title). */
	static JsonNode postJson(URI uri, String bodyJson, Duration timeout, String authHeaderName, String authHeaderValue,
			String secret, Map<String, String> extraHeaders) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
				.timeout(timeout)
				.header("Content-Type", "application/json")
				.header("Accept", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8));
		extraHeaders.forEach(builder::header);
		if (authHeaderValue != null && !authHeaderValue.isBlank()) {
			builder.header(authHeaderName, authHeaderValue);
		}
		return parse(send(builder.build(), secret), secret);
	}

	static JsonNode getJson(URI uri, Duration timeout, String authHeaderName, String authHeaderValue, String secret) {
		return getJson(uri, timeout, authHeaderName, authHeaderValue, secret, Map.of());
	}

	static JsonNode getJson(URI uri, Duration timeout, String authHeaderName, String authHeaderValue, String secret,
			Map<String, String> extraHeaders) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
				.timeout(timeout)
				.header("Accept", "application/json")
				.GET();
		extraHeaders.forEach(builder::header);
		if (authHeaderValue != null && !authHeaderValue.isBlank()) {
			builder.header(authHeaderName, authHeaderValue);
		}
		return parse(send(builder.build(), secret), secret);
	}

	/** Used only when a request carries no timeout of its own (every adapter sets one). */
	private static final Duration FALLBACK_DEADLINE = Duration.ofSeconds(60);

	private static Reply send(HttpRequest request, String secret) {
		// HttpRequest.timeout only limits the wait for the response headers. OpenRouter answers 200 at once and keeps the body open,
		// padded with blanks, while the model is still thinking, so that timeout never fires and one stuck call would hold a slot of
		// the shared provider for as long as the model takes. The deadline below covers the whole exchange, body included.
		Duration deadline = request.timeout().orElse(FALLBACK_DEADLINE);
		CompletableFuture<HttpResponse<String>> pending = CLIENT.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		try {
			HttpResponse<String> response = pending.get(deadline.toMillis(), TimeUnit.MILLISECONDS);
			Map<String, String> headers = new LinkedHashMap<>();
			response.headers().map().forEach((k, v) -> {
				String name = k.toLowerCase(Locale.ROOT);
				if (name.equals("retry-after") || name.startsWith("x-ratelimit")) {
					headers.put(name, v.isEmpty() ? "" : v.get(0));
				}
			});
			return new Reply(response.statusCode(), response.body(), headers);
		}
		catch (TimeoutException e) {
			pending.cancel(true); // closes the connection: nothing keeps waiting for a model that has not finished
			throw new LlmException(Failure.TIMEOUT, "The AI provider did not answer in time.");
		}
		catch (ExecutionException e) {
			Throwable cause = e.getCause() == null ? e : e.getCause();
			if (cause instanceof HttpTimeoutException) {
				throw new LlmException(Failure.TIMEOUT, "The AI provider did not answer in time.");
			}
			String type = cause.getClass().getSimpleName();
			if (type.contains("Timeout")) {
				throw new LlmException(Failure.TIMEOUT, "The AI provider did not answer in time.");
			}
			throw new LlmException(Failure.NETWORK, "The AI provider could not be reached (" + type + ").");
		}
		catch (InterruptedException e) {
			pending.cancel(true);
			Thread.currentThread().interrupt();
			throw new LlmException(Failure.NETWORK, "The request to the AI provider was interrupted.");
		}
	}

	private static JsonNode parse(Reply reply, String secret) {
		int status = reply.status();
		if (status >= 200 && status < 300) {
			JsonNode node;
			try {
				node = JSON.readTree(reply.body());
			}
			catch (RuntimeException e) {
				throw new LlmException(Failure.BAD_RESPONSE, status, "The AI provider returned a response that is not valid JSON.");
			}
			if (node == null || node.isMissingNode() || node.isNull()) {
				throw new LlmException(Failure.BAD_RESPONSE, status, "The AI provider returned an empty response.");
			}
			// Some gateways (OpenRouter among them) answer HTTP 200 with an error object instead of a completion.
			JsonNode error = node.path("error");
			if (error.isObject() && !node.has("choices") && !node.has("candidates") && !node.has("data") && !node.has("models")) {
				int code = error.path("code").isNumber() ? error.path("code").asInt(502) : 502;
				throw failureFor(code >= 400 ? code : 502, reply.body(), secret, reply.headers());
			}
			return node;
		}
		throw failureFor(status, reply.body(), secret, reply.headers());
	}

	static LlmException failureFor(int status, String body, String secret) {
		return failureFor(status, body, secret, Map.of());
	}

	static LlmException failureFor(int status, String body, String secret, Map<String, String> headers) {
		String snippet = snippet(body, secret);
		String lower = body == null ? "" : body.toLowerCase(Locale.ROOT);
		boolean keyProblem = lower.contains("api key not valid") || lower.contains("api_key_invalid")
				|| lower.contains("invalid api key") || lower.contains("incorrect api key");
		if (status == 401 || status == 403 || keyProblem) {
			return new LlmException(Failure.AUTH, status, "The AI provider rejected the credentials (HTTP " + status + ").");
		}
		if (status == 402) {
			return new LlmException(Failure.QUOTA, status, "The AI provider says the account has no credits left for this request (HTTP 402).");
		}
		if (status == 429) {
			Long retryAfter = retryAfterMillis(headers, body);
			boolean daily = lower.contains("per-day") || lower.contains("per day") || lower.contains("daily");
			boolean quota = daily || lower.contains("quota") || lower.contains("billing") || lower.contains("insufficient_quota");
			return quota
					? new LlmException(Failure.QUOTA, status, "The AI provider quota is used up (HTTP 429). " + snippet, retryAfter)
					: new LlmException(Failure.RATE_LIMITED, status, "The AI provider is rate limiting requests (HTTP 429). Try again shortly.", retryAfter);
		}
		if (status == 404 || (status == 400 && modelNotFound(lower))) {
			return new LlmException(Failure.MODEL_UNAVAILABLE, status, "The model or endpoint was not found at the provider (HTTP " + status + "). " + snippet);
		}
		if (status == 408 || status == 504) {
			return new LlmException(Failure.TIMEOUT, status, "The AI provider timed out (HTTP " + status + ").");
		}
		if (status >= 500) {
			return new LlmException(Failure.PROVIDER_ERROR, status, "The AI provider failed (HTTP " + status + "). " + snippet);
		}
		return new LlmException(Failure.INVALID_REQUEST, status, "The AI provider rejected the request (HTTP " + status + "). " + snippet);
	}

	private static boolean modelNotFound(String lowerBody) {
		return lowerBody.contains("is not a valid model") || lowerBody.contains("model not found")
				|| lowerBody.contains("no endpoints found") || lowerBody.contains("model_not_found");
	}

	/**
	 * The provider's own "try again at" hint: a Retry-After header in seconds, or an epoch-millisecond reset time in an
	 * X-RateLimit-Reset header (also repeated inside OpenRouter's error body). Null when the provider gave none.
	 */
	static Long retryAfterMillis(Map<String, String> headers, String body) {
		Long fromHeader = parseWait(headers == null ? null : headers.get("retry-after"), false);
		if (fromHeader != null) {
			return fromHeader;
		}
		Long reset = parseWait(headers == null ? null : headers.get("x-ratelimit-reset"), true);
		if (reset != null) {
			return reset;
		}
		if (body != null && !body.isBlank()) {
			try {
				JsonNode metaHeaders = JSON.readTree(body).path("error").path("metadata").path("headers");
				for (String name : new String[] {"X-RateLimit-Reset", "x-ratelimit-reset"}) {
					Long fromBody = parseWait(metaHeaders.path(name).asString(null), true);
					if (fromBody != null) {
						return fromBody;
					}
				}
			}
			catch (RuntimeException ignored) {
				// A body that is not JSON simply carries no hint.
			}
		}
		return null;
	}

	private static Long parseWait(String value, boolean epochMillis) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			long n = Long.parseLong(value.trim());
			long wait = epochMillis ? n - System.currentTimeMillis() : n * 1000;
			return Math.max(0, Math.min(MAX_RETRY_AFTER_MILLIS, wait));
		}
		catch (NumberFormatException e) {
			return null;
		}
	}

	/** A short excerpt of a provider error body with any occurrence of the secret removed. */
	static String snippet(String body, String secret) {
		if (body == null || body.isBlank()) {
			return "";
		}
		String text = body.replaceAll("\\s+", " ").trim();
		if (secret != null && !secret.isBlank()) {
			text = text.replace(secret, "***");
		}
		text = text.replaceAll("(?i)(key=)[A-Za-z0-9_\\-]{8,}", "$1***");
		text = text.replaceAll("sk-or-v1-[A-Za-z0-9]{6,}", "sk-or-v1-***");
		return text.length() > 220 ? text.substring(0, 220) + "..." : text;
	}
}
