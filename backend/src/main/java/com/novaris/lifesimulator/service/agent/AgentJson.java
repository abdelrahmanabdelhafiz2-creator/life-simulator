package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * JSON handling for everything that crosses between a language model and the backend.
 *
 * <p>Floating-point numbers are read as exact {@link java.math.BigDecimal} (never {@code double}), so an amount a model
 * writes as {@code 1200.10} reaches the plan as exactly that value.
 */
public final class AgentJson {

	public static final JsonMapper MAPPER = JsonMapper.builder()
			.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.build();

	private AgentJson() {
	}

	/** Output that cannot be used: not JSON, wrong shape, wrong version. The message is safe to show. */
	public static class AgentOutputException extends RuntimeException {
		public AgentOutputException(String message) {
			super(message);
		}
	}

	/**
	 * Pulls the JSON object out of a model reply. Models often wrap JSON in prose or a code fence, and reasoning models
	 * prepend {@code <think>} blocks; none of that is part of the answer. Returns the first balanced top-level object.
	 */
	public static String extractObject(String reply) {
		if (reply == null || reply.isBlank()) {
			throw new AgentOutputException("The AI returned an empty answer.");
		}
		String text = reply.replaceAll("(?s)<think>.*?</think>", "").replaceAll("(?s)<thinking>.*?</thinking>", "").trim();
		int start = text.indexOf('{');
		if (start < 0) {
			throw new AgentOutputException("The AI answer contains no JSON object.");
		}
		int depth = 0;
		boolean inString = false;
		boolean escaped = false;
		for (int i = start; i < text.length(); i++) {
			char c = text.charAt(i);
			if (inString) {
				if (escaped) {
					escaped = false;
				}
				else if (c == '\\') {
					escaped = true;
				}
				else if (c == '"') {
					inString = false;
				}
				continue;
			}
			if (c == '"') {
				inString = true;
			}
			else if (c == '{') {
				depth++;
			}
			else if (c == '}') {
				depth--;
				if (depth == 0) {
					return text.substring(start, i + 1);
				}
			}
		}
		throw new AgentOutputException("The AI answer contains an incomplete JSON object.");
	}

	/** Parses a model reply into a JSON object node. */
	public static ObjectNode parseObject(String reply) {
		String json = extractObject(reply);
		try {
			JsonNode node = MAPPER.readTree(json);
			if (!(node instanceof ObjectNode object)) {
				throw new AgentOutputException("The AI answer is not a JSON object.");
			}
			return object;
		}
		catch (AgentOutputException e) {
			throw e;
		}
		catch (RuntimeException e) {
			throw new AgentOutputException("The AI answer is not valid JSON.");
		}
	}

	/** Top-level keys of {@code node} that are not in {@code allowed}. Unknown keys are reported, never executed. */
	public static List<String> unknownKeys(ObjectNode node, Set<String> allowed) {
		List<String> unknown = new ArrayList<>();
		node.propertyNames().forEach(name -> {
			if (!allowed.contains(name)) {
				unknown.add(name);
			}
		});
		return unknown;
	}

	public static String write(Object value) {
		return MAPPER.writeValueAsString(value);
	}

	public static JsonNode tree(Object value) {
		return MAPPER.valueToTree(value);
	}
}
