package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.novaris.lifesimulator.service.agent.AgentTool.PlanRejectedException;

import tools.jackson.databind.JsonNode;

/**
 * Reads tool arguments from untrusted JSON. Every accessor checks type and bounds and records an error instead of
 * guessing; {@link #finish()} reports keys nobody read, so an argument the tool does not understand is refused rather
 * than silently ignored.
 */
final class ArgReader {

	private final String where;
	private final JsonNode node;
	private final Set<String> seen = new HashSet<>();
	private final List<String> errors = new ArrayList<>();

	ArgReader(String where, JsonNode node) {
		this.where = where;
		if (node == null || node.isNull() || node.isMissingNode()) {
			this.node = AgentJson.MAPPER.createObjectNode();
		}
		else if (node.isObject()) {
			this.node = node;
		}
		else {
			this.node = AgentJson.MAPPER.createObjectNode();
			errors.add(where + ": arguments must be a JSON object.");
		}
	}

	void error(String message) {
		errors.add(where + ": " + message);
	}

	/** Takes over the errors of a nested reader (already prefixed with its own location). */
	void addErrors(List<String> nested) {
		errors.addAll(nested);
	}

	/** Lets nested readers call {@link #array} and friends for elements of a list. */
	JsonNode raw() {
		return node;
	}

	boolean has(String key) {
		JsonNode v = node.get(key);
		return v != null && !v.isNull();
	}

	String string(String key, boolean required, int maxLength) {
		seen.add(key);
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			if (required) {
				error("\"" + key + "\" is required.");
			}
			return null;
		}
		if (!v.isString()) {
			error("\"" + key + "\" must be text.");
			return null;
		}
		String text = v.asString().trim();
		if (text.isEmpty()) {
			if (required) {
				error("\"" + key + "\" must not be empty.");
			}
			return null;
		}
		if (text.length() > maxLength) {
			error("\"" + key + "\" is longer than " + maxLength + " characters.");
			return null;
		}
		return text;
	}

	BigDecimal decimal(String key, boolean required, BigDecimal min, BigDecimal max) {
		seen.add(key);
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			if (required) {
				error("\"" + key + "\" is required.");
			}
			return null;
		}
		BigDecimal value = toDecimal(v);
		if (value == null) {
			error("\"" + key + "\" must be a plain number.");
			return null;
		}
		if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
			error("\"" + key + "\" must be between " + min.toPlainString() + " and " + max.toPlainString() + ".");
			return null;
		}
		return value;
	}

	Integer integer(String key, boolean required, int min, int max) {
		BigDecimal value = decimal(key, required, BigDecimal.valueOf(min), BigDecimal.valueOf(max));
		if (value == null) {
			return null;
		}
		if (value.stripTrailingZeros().scale() > 0) {
			error("\"" + key + "\" must be a whole number.");
			return null;
		}
		return value.setScale(0, RoundingMode.UNNECESSARY).intValueExact();
	}

	Long longValue(String key) {
		seen.add(key);
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			return null;
		}
		BigDecimal value = toDecimal(v);
		if (value == null || value.stripTrailingZeros().scale() > 0 || value.abs().compareTo(new BigDecimal("9007199254740991")) > 0) {
			error("\"" + key + "\" must be a whole number.");
			return null;
		}
		return value.longValueExact();
	}

	LocalDate date(String key) {
		seen.add(key);
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			return null;
		}
		try {
			LocalDate date = LocalDate.parse(v.asString());
			if (date.getYear() < 2000 || date.getYear() > 2200) {
				error("\"" + key + "\" is outside a sensible range.");
				return null;
			}
			return date;
		}
		catch (DateTimeParseException e) {
			error("\"" + key + "\" must be a date like 2027-06-30.");
			return null;
		}
	}

	String oneOf(String key, Set<String> allowed, String defaultValue) {
		String v = string(key, false, 40);
		if (v == null) {
			return defaultValue;
		}
		String upper = v.toUpperCase(java.util.Locale.ROOT);
		if (!allowed.contains(upper)) {
			error("\"" + key + "\" must be one of " + new java.util.TreeSet<>(allowed) + ".");
			return defaultValue;
		}
		return upper;
	}

	/** The array under {@code key} (an empty list node when absent), or null after recording an error. */
	JsonNode array(String key, int maxItems) {
		seen.add(key);
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			return AgentJson.MAPPER.createArrayNode();
		}
		if (!v.isArray()) {
			error("\"" + key + "\" must be a list.");
			return null;
		}
		if (v.size() > maxItems) {
			error("\"" + key + "\" has more than " + maxItems + " entries.");
			return null;
		}
		return v;
	}

	JsonNode object(String key) {
		seen.add(key);
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			return null;
		}
		if (!v.isObject()) {
			error("\"" + key + "\" must be an object.");
			return null;
		}
		return v;
	}

	/** Records an error for every key that no accessor read. */
	void finish() {
		node.propertyNames().forEach(name -> {
			if (!seen.contains(name)) {
				error("unknown argument \"" + name + "\".");
			}
		});
	}

	List<String> errors() {
		return errors;
	}

	void throwIfInvalid() {
		finish();
		if (!errors.isEmpty()) {
			throw new PlanRejectedException(errors);
		}
	}

	static BigDecimal toDecimal(JsonNode v) {
		if (v.isNumber()) {
			return v.decimalValue();
		}
		if (v.isString()) {
			String s = v.asString().trim();
			if (s.matches("-?\\d{1,15}(\\.\\d{1,10})?")) {
				return new BigDecimal(s);
			}
		}
		return null;
	}
}
