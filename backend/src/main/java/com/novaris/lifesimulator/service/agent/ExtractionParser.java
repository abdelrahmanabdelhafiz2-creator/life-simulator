package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.agent.AgentDtos;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads the answer of the extraction task strictly. The model's text is never trusted: it must be one JSON object of the
 * versioned schema, unknown keys are reported and ignored, and every change is only <i>parsed</i> here (its meaning,
 * bounds and grounding in the user's words are checked afterwards). A single malformed change is reported and skipped; an
 * unusable document as a whole is an {@link AgentOutputException}, which the caller may repair once and otherwise reports.
 */
@Component
public class ExtractionParser {

	public static final int MAX_CHANGES = 40;
	private static final Set<String> ROOT_KEYS = Set.of("schemaVersion", "objective", "decisionType", "currency", "changes", "ambiguities", "openQuestions");
	private static final Set<String> CHANGE_KEYS = Set.of("scope", "item", "field", "action", "value", "period", "certainty", "isCorrection", "evidence");

	/** One change as the model wrote it: nothing here is validated against the catalogue yet. */
	public record RawChange(String scope, String item, String field, String action, JsonNode value, String period, String certainty,
			boolean correction, String evidence) {
	}

	/** {@code currency}: the ISO 4217 code the model says the user named, unvalidated (checked against the user's words later). */
	public record ParsedExtraction(String objective, String decisionType, List<RawChange> changes, List<String> ambiguities,
			List<String> openQuestions, List<String> problems, String currency) {

		public ParsedExtraction(String objective, String decisionType, List<RawChange> changes, List<String> ambiguities,
				List<String> openQuestions, List<String> problems) {
			this(objective, decisionType, changes, ambiguities, openQuestions, problems, null);
		}
	}

	/** Schema version of the coordinated answer to one user message (reply plus structured changes). */
	public static final String TURN_SCHEMA_VERSION = "2.0";
	private static final Set<String> TURN_KEYS = Set.of("schemaVersion", "chatResponse", "decisionUnderstanding", "objective", "decisionType", "currency",
			"changes", "missingInformation", "ambiguities", "openConflicts", "clarificationQuestions", "readiness", "openQuestions");
	private static final Set<String> READINESS = Set.of("NEEDS_INFORMATION", "NEEDS_CLARIFICATION", "READY_FOR_VALIDATION");
	public static final int MAX_REPLY_LENGTH = 4000;

	/** A required input the model says is missing. */
	public record MissingField(String field, String reason) {
	}

	/** The coordinated answer: the visible reply, the extraction part (validated later like any extraction) and the advisory state. */
	public record ParsedTurn(String chatResponse, ParsedExtraction extraction, List<MissingField> missing, List<String> clarificationQuestions,
			List<String> conflicts, String readiness) {
	}

	/**
	 * Reads the coordinated answer strictly. It must be one JSON object of schema 2.0 with a non-empty {@code chatResponse};
	 * anything else is an {@link AgentOutputException} (the caller repairs once). The changes are parsed exactly like an
	 * extraction's, so the same grounding and validation apply afterwards.
	 */
	public ParsedTurn parseTurn(String reply) {
		ObjectNode root = AgentJson.parseObject(reply);
		List<String> problems = new ArrayList<>();
		for (String key : AgentJson.unknownKeys(root, TURN_KEYS)) {
			problems.add("The AI answer contained an unknown key \"" + key + "\", which was ignored.");
		}
		JsonNode version = root.get("schemaVersion");
		if (version == null || !version.isString() || !TURN_SCHEMA_VERSION.equals(version.asString())) {
			throw new AgentOutputException("The answer must set schemaVersion to \"" + TURN_SCHEMA_VERSION + "\".");
		}
		JsonNode chat = root.get("chatResponse");
		if (chat == null || !chat.isString() || chat.asString().isBlank()) {
			throw new AgentOutputException("\"chatResponse\" must be a non-empty text.");
		}
		String chatText = LifeSimulatorAgent.cleanReply(chat.asString());
		if (chatText.isBlank()) {
			throw new AgentOutputException("\"chatResponse\" must be a non-empty text.");
		}
		JsonNode du = root.get("decisionUnderstanding");
		JsonNode src = du instanceof ObjectNode ? du : root;
		String objective = objective(src.get("objective"));
		if (objective == null && src != root) {
			objective = objective(root.get("objective"));
		}
		String decisionType = text(src, "decisionType", 24);
		String currency = text(src, "currency", 8);
		if (src != root) {
			decisionType = decisionType != null ? decisionType : text(root, "decisionType", 24);
			currency = currency != null ? currency : text(root, "currency", 8);
		}
		List<RawChange> changes = changes(root, problems);
		List<MissingField> missing = new ArrayList<>();
		JsonNode m = root.get("missingInformation");
		if (m != null && m.isArray()) {
			for (JsonNode n : m) {
				if (missing.size() >= 10) {
					break;
				}
				if (n.isObject() && text(n, "field", 40) != null) {
					missing.add(new MissingField(text(n, "field", 40), text(n, "reason", 300)));
				}
				else if (n.isString() && !n.asString().isBlank()) {
					missing.add(new MissingField(cut(n.asString(), 40), null));
				}
			}
		}
		List<String> conflicts = new ArrayList<>();
		JsonNode oc = root.get("openConflicts");
		if (oc != null && oc.isArray()) {
			for (JsonNode n : oc) {
				if (conflicts.size() >= 10) {
					break;
				}
				if (n.isObject()) {
					conflicts.add(cut((text(n, "field", 40) == null ? "" : text(n, "field", 40) + ": ") + (text(n, "recordedValue", 100) == null ? "?" : text(n, "recordedValue", 100))
							+ " recorded, " + (text(n, "newStatement", 200) == null ? "?" : text(n, "newStatement", 200)) + " stated", 300));
				}
				else if (n.isString() && !n.asString().isBlank()) {
					conflicts.add(cut(n.asString(), 300));
				}
			}
		}
		String readiness = text(root, "readiness", 24);
		if (readiness != null && !READINESS.contains(readiness.toUpperCase(java.util.Locale.ROOT))) {
			problems.add("Unknown readiness \"" + readiness + "\" was ignored.");
			readiness = null;
		}
		List<String> questions = new ArrayList<>(strings(root.get("clarificationQuestions")));
		ParsedExtraction extraction = new ParsedExtraction(objective, decisionType, List.copyOf(changes), strings(root.get("ambiguities")),
				strings(root.get("openQuestions")), List.copyOf(problems), currency);
		return new ParsedTurn(chatText, extraction, List.copyOf(missing), List.copyOf(questions), List.copyOf(conflicts),
				readiness == null ? null : readiness.toUpperCase(java.util.Locale.ROOT));
	}

	private static String cut(String s, int max) {
		String t = s.trim();
		return t.length() > max ? t.substring(0, max) : t;
	}

	public ParsedExtraction parse(String reply) {
		ObjectNode root = AgentJson.parseObject(reply);
		List<String> problems = new ArrayList<>();
		for (String key : AgentJson.unknownKeys(root, ROOT_KEYS)) {
			problems.add("The AI answer contained an unknown key \"" + key + "\", which was ignored.");
		}
		JsonNode version = root.get("schemaVersion");
		if (version == null || !version.isString() || !AgentDtos.SCHEMA_VERSION.equals(version.asString())) {
			throw new AgentOutputException("The extraction must set schemaVersion to \"" + AgentDtos.SCHEMA_VERSION + "\".");
		}
		List<RawChange> changes = changes(root, problems);
		return new ParsedExtraction(objective(root.get("objective")), text(root, "decisionType", 24), List.copyOf(changes),
				strings(root.get("ambiguities")), strings(root.get("openQuestions")), List.copyOf(problems), text(root, "currency", 8));
	}

	private static List<RawChange> changes(ObjectNode root, List<String> problems) {
		JsonNode changesNode = root.get("changes");
		if (changesNode == null || changesNode.isNull()) {
			changesNode = AgentJson.MAPPER.createArrayNode();
		}
		if (!changesNode.isArray()) {
			throw new AgentOutputException("\"changes\" must be a list.");
		}
		if (changesNode.size() > MAX_CHANGES) {
			throw new AgentOutputException("\"changes\" may hold at most " + MAX_CHANGES + " entries.");
		}
		List<RawChange> changes = new ArrayList<>();
		int number = 0;
		for (JsonNode c : changesNode) {
			number++;
			if (!(c instanceof ObjectNode obj)) {
				problems.add("Change " + number + " is not an object and was skipped.");
				continue;
			}
			for (String key : AgentJson.unknownKeys(obj, CHANGE_KEYS)) {
				problems.add("Change " + number + " contained an unknown key \"" + key + "\", which was ignored.");
			}
			String scope = text(obj, "scope", 24);
			String action = text(obj, "action", 24);
			if (scope == null || action == null) {
				problems.add("Change " + number + " needs a scope and an action and was skipped.");
				continue;
			}
			JsonNode corr = obj.get("isCorrection");
			changes.add(new RawChange(scope, text(obj, "item", 200), text(obj, "field", 40), action, obj.get("value"), text(obj, "period", 8),
					text(obj, "certainty", 16), corr != null && corr.isBoolean() && corr.asBoolean(), text(obj, "evidence", 500)));
		}
		return changes;
	}

	private static String objective(JsonNode node) {
		if (node == null || node.isNull()) {
			return null;
		}
		if (node.isObject()) {
			node = node.get("value");
			if (node == null || node.isNull()) {
				return null;
			}
		}
		if (!node.isString()) {
			return null;
		}
		String s = node.asString().trim();
		return s.isEmpty() ? null : s.length() > 2000 ? s.substring(0, 2000) : s;
	}

	private static String text(JsonNode obj, String key, int max) {
		JsonNode v = obj.get(key);
		if (v == null || v.isNull() || !v.isString()) {
			return null;
		}
		String s = v.asString().trim();
		if (s.isEmpty()) {
			return null;
		}
		return s.length() > max ? s.substring(0, max) : s;
	}

	private static List<String> strings(JsonNode node) {
		List<String> out = new ArrayList<>();
		if (node != null && node.isArray()) {
			for (JsonNode n : node) {
				if (n.isString() && !n.asString().isBlank() && out.size() < 10) {
					String s = n.asString().trim();
					out.add(s.length() > 300 ? s.substring(0, 300) : s);
				}
			}
		}
		return List.copyOf(out);
	}
}
