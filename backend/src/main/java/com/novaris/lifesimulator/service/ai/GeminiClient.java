package com.novaris.lifesimulator.service.ai;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/**
 * Gemini API adapter ({@code generateContent}, header {@code x-goog-api-key}). The request and response shapes were
 * verified against the live API with the operator's key (see {@code GeminiLiveIntegrationTests}).
 */
@Component
public class GeminiClient implements LlmClient {

	private static final String AUTH_HEADER = "x-goog-api-key";

	@Override
	public Protocol protocol() {
		return Protocol.GEMINI_GENERATE_CONTENT;
	}

	@Override
	public LlmResponse generate(ProviderConfig config, LlmRequest request) {
		if (!config.hasApiKey()) {
			throw new LlmException(Failure.NOT_CONFIGURED, "No Gemini API key is configured.");
		}
		if (!config.hasModel()) {
			throw new LlmException(Failure.NOT_CONFIGURED, "No Gemini model is selected.");
		}
		String model = stripModelPrefix(config.model());
		URI uri = URI.create(trimSlash(config.baseUrl()) + "/models/" + URLEncoder.encode(model, StandardCharsets.UTF_8) + ":generateContent");

		ObjectNode body = LlmHttp.JSON.createObjectNode();
		if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
			body.putObject("systemInstruction").putArray("parts").addObject().put("text", request.systemPrompt());
		}
		ArrayNode contents = body.putArray("contents");
		for (LlmMessage message : request.messages()) {
			ObjectNode content = contents.addObject();
			content.put("role", "assistant".equals(message.role()) ? "model" : "user");
			content.putArray("parts").addObject().put("text", message.content());
		}
		ObjectNode generation = body.putObject("generationConfig");
		generation.put("temperature", request.temperature());
		if (request.maxOutputTokens() != null) {
			generation.put("maxOutputTokens", request.maxOutputTokens());
		}
		if (request.jsonOutput()) {
			generation.put("responseMimeType", "application/json");
		}

		long started = System.nanoTime();
		JsonNode root = LlmHttp.postJson(uri, body.toString(), config.timeout(), AUTH_HEADER, config.apiKey(), config.apiKey());
		long millis = (System.nanoTime() - started) / 1_000_000;

		JsonNode blocked = root.path("promptFeedback").path("blockReason");
		if (!blocked.isMissingNode() && !blocked.isNull()) {
			throw new LlmException(Failure.BAD_RESPONSE, "Gemini blocked the request (" + blocked.asString() + ").");
		}
		JsonNode candidate = root.path("candidates").path(0);
		StringBuilder text = new StringBuilder();
		for (JsonNode part : candidate.path("content").path("parts")) {
			if (part.path("thought").asBoolean(false)) {
				continue;
			}
			JsonNode t = part.get("text");
			if (t != null && !t.isNull()) {
				text.append(t.asString());
			}
		}
		if (text.toString().isBlank()) {
			String finish = candidate.path("finishReason").asString("unknown");
			throw new LlmException(Failure.BAD_RESPONSE, "Gemini returned no text (finish reason: " + finish + ").");
		}
		JsonNode usage = root.path("usageMetadata");
		return new LlmResponse(text.toString(), model,
				usage.has("promptTokenCount") ? usage.path("promptTokenCount").asInt() : null,
				usage.has("candidatesTokenCount") ? usage.path("candidatesTokenCount").asInt() : null, millis);
	}

	@Override
	public List<ModelInfo> listModels(ProviderConfig config) {
		if (!config.hasApiKey()) {
			throw new LlmException(Failure.NOT_CONFIGURED, "No Gemini API key is configured.");
		}
		List<ModelInfo> models = new ArrayList<>();
		String pageToken = null;
		for (int page = 0; page < 5; page++) {
			String url = trimSlash(config.baseUrl()) + "/models?pageSize=100"
					+ (pageToken == null ? "" : "&pageToken=" + URLEncoder.encode(pageToken, StandardCharsets.UTF_8));
			JsonNode root = LlmHttp.getJson(URI.create(url), config.timeout(), AUTH_HEADER, config.apiKey(), config.apiKey());
			for (JsonNode m : root.path("models")) {
				boolean generates = false;
				for (JsonNode method : m.path("supportedGenerationMethods")) {
					if ("generateContent".equals(method.asString())) {
						generates = true;
					}
				}
				models.add(new ModelInfo(stripModelPrefix(m.path("name").asString("")), m.path("displayName").asString(""), generates));
			}
			pageToken = root.path("nextPageToken").asString(null);
			if (pageToken == null || pageToken.isBlank()) {
				break;
			}
		}
		return models;
	}

	private static String stripModelPrefix(String model) {
		String m = model == null ? "" : model.trim();
		return m.startsWith("models/") ? m.substring("models/".length()) : m;
	}

	private static String trimSlash(String url) {
		return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
	}
}
