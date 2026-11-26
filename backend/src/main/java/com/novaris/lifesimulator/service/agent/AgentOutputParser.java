package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.agent.AgentDtos;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentTurn;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.OperationProposal;
import com.novaris.lifesimulator.dto.agent.AgentDtos.PlanStep;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Strict parser for the three structured answers a model can give (conversation turn, analysis plan, explanation).
 * Wrong types, wrong versions, missing required fields and oversize values are rejected with a readable message; keys
 * the schema does not define are reported as warnings and dropped, never interpreted.
 */
@Component
public class AgentOutputParser {

	public static final int MAX_STEPS = 8;
	private static final Set<String> SEVERITIES = Set.of("REQUIRED", "OPTIONAL", "QUALITY");
	private static final Set<String> TURN_KEYS = Set.of("schemaVersion", "reply", "operations", "questions", "readyToAnalyze");
	private static final Set<String> PLAN_KEYS = Set.of("schemaVersion", "intent", "capability", "steps", "assumptions", "missingInformation",
			"clarification", "expectedOutputs");
	private static final Set<String> NARRATIVE_KEYS = Set.of("summary", "keyFindings", "recommendations", "assumptions", "limitations",
			"followUpQuestions");

	public record ParsedTurn(AgentTurn turn, List<String> warnings) {
	}

	public record ParsedPlan(AgentPlan plan, List<String> warnings) {
	}

	public record ParsedNarrative(AnalysisNarrative narrative, List<String> warnings) {
	}

	/* ---------- conversation turn ---------- */

	public ParsedTurn parseTurn(String reply) {
		ObjectNode root = AgentJson.parseObject(reply);
		List<String> warnings = unknown(root, TURN_KEYS);
		requireVersion(root);
		String text = requiredString(root, "reply", 4000);
		List<OperationProposal> operations = new ArrayList<>();
		JsonNode ops = root.get("operations");
		if (ops != null && !ops.isNull()) {
			if (!ops.isArray()) {
				throw new AgentOutputException("\"operations\" must be a list.");
			}
			if (ops.size() > 12) {
				throw new AgentOutputException("\"operations\" has more than 12 entries.");
			}
			for (JsonNode o : ops) {
				if (!o.isObject()) {
					throw new AgentOutputException("Every operation must be an object.");
				}
				String op = optionalString(o, "op", 40);
				if (op == null) {
					throw new AgentOutputException("An operation has no \"op\".");
				}
				JsonNode fields = o.get("fields");
				if (fields != null && !fields.isNull() && !fields.isObject()) {
					throw new AgentOutputException("The \"fields\" of an operation must be an object.");
				}
				operations.add(new OperationProposal(op, optionalString(o, "certainty", 20), optionalString(o, "evidence", 400),
						fields == null || fields.isNull() ? AgentJson.MAPPER.createObjectNode() : fields));
			}
		}
		List<MissingInfo> questions = missing(root.get("questions"), 5);
		Boolean ready = root.hasNonNull("readyToAnalyze") && root.get("readyToAnalyze").isBoolean() ? root.get("readyToAnalyze").asBoolean() : Boolean.FALSE;
		return new ParsedTurn(new AgentTurn(AgentDtos.SCHEMA_VERSION, text, operations, questions, ready), warnings);
	}

	/* ---------- analysis plan ---------- */

	public ParsedPlan parsePlan(String reply) {
		ObjectNode root = AgentJson.parseObject(reply);
		List<String> warnings = unknown(root, PLAN_KEYS);
		requireVersion(root);
		String intent = requiredString(root, "intent", 500);
		String capability = requiredString(root, "capability", 60);
		JsonNode stepsNode = root.get("steps");
		if (stepsNode == null || !stepsNode.isArray()) {
			throw new AgentOutputException("\"steps\" must be a list.");
		}
		if (stepsNode.size() > MAX_STEPS) {
			throw new AgentOutputException("The plan has more than " + MAX_STEPS + " steps.");
		}
		List<PlanStep> steps = new ArrayList<>();
		for (JsonNode s : stepsNode) {
			if (!s.isObject()) {
				throw new AgentOutputException("Every step must be an object.");
			}
			String tool = optionalString(s, "tool", 60);
			if (tool == null) {
				throw new AgentOutputException("A step has no \"tool\".");
			}
			JsonNode args = s.get("args");
			if (args != null && !args.isNull() && !args.isObject()) {
				throw new AgentOutputException("The \"args\" of step \"" + tool + "\" must be an object.");
			}
			steps.add(new PlanStep(tool, args == null || args.isNull() ? AgentJson.MAPPER.createObjectNode() : args));
		}
		AgentPlan plan = new AgentPlan(AgentDtos.SCHEMA_VERSION, intent, capability, steps, strings(root.get("assumptions"), 20, 500),
				missing(root.get("missingInformation"), 20), optionalString(root, "clarification", 500), strings(root.get("expectedOutputs"), 20, 300));
		return new ParsedPlan(plan, warnings);
	}

	/* ---------- explanation ---------- */

	public ParsedNarrative parseNarrative(String reply) {
		ObjectNode root = AgentJson.parseObject(reply);
		List<String> warnings = unknown(root, NARRATIVE_KEYS);
		String summary = requiredString(root, "summary", 1500);
		AnalysisNarrative narrative = new AnalysisNarrative(summary, strings(root.get("keyFindings"), 8, 600),
				strings(root.get("recommendations"), 8, 600), strings(root.get("assumptions"), 8, 600), strings(root.get("limitations"), 8, 600),
				strings(root.get("followUpQuestions"), 5, 400));
		return new ParsedNarrative(narrative, warnings);
	}

	/* ---------- helpers ---------- */

	private static List<String> unknown(ObjectNode root, Set<String> allowed) {
		List<String> warnings = new ArrayList<>();
		for (String key : AgentJson.unknownKeys(root, allowed)) {
			warnings.add("The AI added a field \"" + key + "\" that Life Simulator does not use; it was ignored.");
		}
		return warnings;
	}

	private static void requireVersion(ObjectNode root) {
		JsonNode v = root.get("schemaVersion");
		if (v == null || !v.isString() || !AgentDtos.SCHEMA_VERSION.equals(v.asString())) {
			throw new AgentOutputException("Unsupported schemaVersion: expected \"" + AgentDtos.SCHEMA_VERSION + "\".");
		}
	}

	private static String requiredString(JsonNode node, String key, int max) {
		String v = optionalString(node, key, max);
		if (v == null) {
			throw new AgentOutputException("\"" + key + "\" is required.");
		}
		return v;
	}

	private static String optionalString(JsonNode node, String key, int max) {
		JsonNode v = node.get(key);
		if (v == null || v.isNull()) {
			return null;
		}
		if (!v.isString()) {
			throw new AgentOutputException("\"" + key + "\" must be text.");
		}
		String text = v.asString().trim();
		if (text.isEmpty()) {
			return null;
		}
		if (text.length() > max) {
			throw new AgentOutputException("\"" + key + "\" is longer than " + max + " characters.");
		}
		return text;
	}

	private static List<String> strings(JsonNode node, int maxItems, int maxLength) {
		List<String> out = new ArrayList<>();
		if (node == null || node.isNull()) {
			return out;
		}
		if (!node.isArray()) {
			throw new AgentOutputException("A list of text was expected.");
		}
		if (node.size() > maxItems) {
			throw new AgentOutputException("A list has more than " + maxItems + " entries.");
		}
		for (JsonNode n : node) {
			if (!n.isString()) {
				throw new AgentOutputException("A list entry must be text.");
			}
			String s = n.asString().trim();
			if (s.length() > maxLength) {
				throw new AgentOutputException("A list entry is longer than " + maxLength + " characters.");
			}
			if (!s.isEmpty()) {
				out.add(s);
			}
		}
		return out;
	}

	private static List<MissingInfo> missing(JsonNode node, int maxItems) {
		List<MissingInfo> out = new ArrayList<>();
		if (node == null || node.isNull()) {
			return out;
		}
		if (!node.isArray() || node.size() > maxItems) {
			throw new AgentOutputException("Missing-information entries must be a list of at most " + maxItems + ".");
		}
		for (JsonNode m : node) {
			if (!m.isObject()) {
				throw new AgentOutputException("Every missing-information entry must be an object.");
			}
			String severity = optionalString(m, "severity", 20);
			String normalized = severity == null ? "OPTIONAL" : severity.toUpperCase(Locale.ROOT);
			if (!SEVERITIES.contains(normalized)) {
				throw new AgentOutputException("Missing-information severity must be REQUIRED, OPTIONAL or QUALITY.");
			}
			String question = optionalString(m, "question", 500);
			String field = optionalString(m, "field", 100);
			if (question == null && field == null) {
				continue;
			}
			out.add(new MissingInfo(field == null ? "" : field, normalized, question == null ? "" : question));
		}
		return out;
	}
}
