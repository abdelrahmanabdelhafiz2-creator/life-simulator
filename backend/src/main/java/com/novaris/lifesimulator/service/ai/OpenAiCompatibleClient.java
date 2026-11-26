package com.novaris.lifesimulator.service.ai;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/**
 * Adapter for the OpenAI chat-completions protocol, which LM Studio implements locally
 * ({@code POST /v1/chat/completions}, {@code GET /v1/models}). LM Studio needs no API key; a bearer token is sent
 * only when one is configured. Providers differ in structured-output support, so {@code response_format} is sent
 * only to api.openai.com; elsewhere the prompt asks for JSON and the caller parses defensively.
 */
@Component
public class OpenAiCompatibleClient implements LlmClient {

	@Override
	public Protocol protocol() {
		return Protocol.OPENAI_CHAT_COMPLETIONS;
	}

	@Override
	public LlmResponse generate(ProviderConfig config, LlmRequest request) {
		if (!config.hasModel()) {
			throw new LlmException(Failure.NOT_CONFIGURED, "No model is selected for this provider.");
		}
		if (config.type().requiresApiKey() && !config.hasApiKey()) {
			throw new LlmException(Failure.NOT_CONFIGURED, "This provider needs an API key and none is configured.");
		}
		URI uri = URI.create(trimSlash(config.baseUrl()) + "/chat/completions");
		ObjectNode body = LlmHttp.JSON.createObjectNode();
		body.put("model", config.model());
		ArrayNode messages = body.putArray("messages");
		if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
			messages.addObject().put("role", "system").put("content", request.systemPrompt());
		}
		for (LlmMessage message : request.messages()) {
			messages.addObject().put("role", message.role()).put("content", message.content());
		}
		body.put("temperature", request.temperature());
		body.put("stream", false);
		if (request.maxOutputTokens() != null) {
			body.put("max_tokens", request.maxOutputTokens());
		}
		if (request.jsonOutput() && (isOpenAiHost(config.baseUrl()) || config.type() == ProviderType.OPENROUTER)) {
			// Verified against OpenRouter with the approved system model: the parameter is accepted and the answer is one JSON object.
			body.putObject("response_format").put("type", "json_object");
		}

		long started = System.nanoTime();
		JsonNode root = LlmHttp.postJson(uri, body.toString(), config.timeout(), "Authorization",
				config.hasApiKey() ? "Bearer " + config.apiKey() : null, config.apiKey(), attributionHeaders(config));
		long millis = (System.nanoTime() - started) / 1_000_000;

		JsonNode choice = root.path("choices").path(0);
		String text = choice.path("message").path("content").asString("");
		if (text.isBlank()) {
			throw new LlmException(Failure.BAD_RESPONSE,
					"The model returned no text. Reasoning models sometimes need a larger token budget or a different model.");
		}
		JsonNode usage = root.path("usage");
		return new LlmResponse(text, root.path("model").asString(config.model()),
				usage.has("prompt_tokens") ? usage.path("prompt_tokens").asInt() : null,
				usage.has("completion_tokens") ? usage.path("completion_tokens").asInt() : null, millis);
	}

	@Override
	public List<ModelInfo> listModels(ProviderConfig config) {
		URI uri = URI.create(trimSlash(config.baseUrl()) + "/models");
		JsonNode root = LlmHttp.getJson(uri, config.timeout(), "Authorization",
				config.hasApiKey() ? "Bearer " + config.apiKey() : null, config.apiKey(), attributionHeaders(config));
		List<ModelInfo> models = new ArrayList<>();
		for (JsonNode m : root.path("data")) {
			String id = m.path("id").asString("");
			if (!id.isBlank()) {
				// Embedding models cannot generate text; LM Studio lists them next to chat models.
				boolean embedding = id.toLowerCase(Locale.ROOT).contains("embed");
				models.add(new ModelInfo(id, id, !embedding));
			}
		}
		return models;
	}

	/** OpenRouter's optional app-attribution header. Not a secret; sent only to OpenRouter. */
	private static java.util.Map<String, String> attributionHeaders(ProviderConfig config) {
		return config.type() == ProviderType.OPENROUTER ? java.util.Map.of("X-Title", "Life Simulator") : java.util.Map.of();
	}

	private static boolean isOpenAiHost(String baseUrl) {
		try {
			return "api.openai.com".equalsIgnoreCase(URI.create(baseUrl).getHost());
		}
		catch (RuntimeException e) {
			return false;
		}
	}

	private static String trimSlash(String url) {
		return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
	}
}
