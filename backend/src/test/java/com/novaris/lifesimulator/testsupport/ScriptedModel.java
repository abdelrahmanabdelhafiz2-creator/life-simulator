package com.novaris.lifesimulator.testsupport;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.novaris.lifesimulator.testsupport.FakeLlmServer.Recorded;
import com.novaris.lifesimulator.testsupport.FakeLlmServer.Reply;

/**
 * A scripted stand-in for a language model. It recognises which Agent task a request is for (from the task template that
 * is part of the system prompt) and answers with whatever the test scripted for that task. It is a <b>test double</b>:
 * nothing it says comes from a real model.
 *
 * <p>A conversation message runs two tasks: {@link Task#EXTRACT} (structured JSON, never shown to the user) and
 * {@link Task#REPLY} (plain text, the visible answer). An analysis runs {@link Task#PLAN} and {@link Task#EXPLAIN}.
 */
public final class ScriptedModel {

	/**
	 * TURN is the coordinated answer to a chat message (schema 2.0: reply plus changes in one JSON object). Unless a test
	 * scripts it directly ({@link #turnWith}), it is composed from what the test scripted for REPLY (the chatResponse) and
	 * EXTRACT (the changes), so an error scripted for either one makes the whole turn fail, as a real single request would.
	 * EXTRACT alone is the re-reading of a message whose turn failed.
	 */
	public enum Task { TURN, REPLY, EXTRACT, PLAN, EXPLAIN, OTHER }

	/** One request the model received. */
	public record Seen(Task task, String system, String lastUser, String body) {
	}

	/** An extraction that finds nothing: a greeting, a thank-you. */
	public static final String NOTHING = extraction();

	private final List<Seen> seen = new ArrayList<>();
	private volatile Function<String, Reply> reply = body -> Reply.chat("OK");
	private volatile Function<String, Reply> extract = body -> Reply.chat(NOTHING);
	private volatile Function<String, Reply> plan = body -> Reply.chat("{}");
	private volatile Function<String, Reply> explain = body -> Reply.chat("{}");

	public ScriptedModel reply(String text) { this.reply = b -> Reply.chat(text); return this; }
	public ScriptedModel extract(String json) { this.extract = b -> Reply.chat(json); return this; }
	public ScriptedModel plan(String content) { this.plan = b -> Reply.chat(content); return this; }
	public ScriptedModel explain(String content) { this.explain = b -> Reply.chat(content); return this; }
	public ScriptedModel replyWith(Function<String, Reply> f) { this.reply = f; return this; }
	public ScriptedModel extractWith(Function<String, Reply> f) { this.extract = f; return this; }
	public ScriptedModel planWith(Function<String, Reply> f) { this.plan = f; return this; }
	public ScriptedModel explainWith(Function<String, Reply> f) { this.explain = f; return this; }
	/** Scripts the coordinated answer directly (overrides the composition of REPLY and EXTRACT). */
	public ScriptedModel turnWith(Function<String, Reply> f) { this.turn = f; return this; }

	private volatile Function<String, Reply> turn = null;

	private static final tools.jackson.databind.json.JsonMapper MAPPER = tools.jackson.databind.json.JsonMapper.builder().build();

	/** The coordinated answer composed from the scripted extraction (changes) and reply (chatResponse). */
	private Reply composeTurn(String body) {
		if (turn != null) {
			return turn.apply(body);
		}
		Reply e = extract.apply(body);
		if (e.status() != 200) {
			return e;
		}
		Reply rp = reply.apply(body);
		if (rp.status() != 200) {
			return rp;
		}
		String extracted = contentOf(e.body());
		String replyText = contentOf(rp.body());
		try {
			var node = MAPPER.readTree(extracted);
			if (!(node instanceof tools.jackson.databind.node.ObjectNode o)) {
				return e;
			}
			o.put("schemaVersion", "2.0");
			o.put("chatResponse", replyText);
			Reply combined = Reply.chat(MAPPER.writeValueAsString(o));
			return new Reply(combined.status(), combined.body(), Math.max(e.delayMillis(), rp.delayMillis()), combined.headers(), Math.max(e.stallMillis(), rp.stallMillis()));
		}
		catch (RuntimeException notJson) {
			return e; // an unusable scripted extraction stays unusable as a turn
		}
	}

	private static String contentOf(String completionBody) {
		try {
			return MAPPER.readTree(completionBody).path("choices").path(0).path("message").path("content").asString("");
		}
		catch (RuntimeException ex) {
			return "";
		}
	}

	/** A coordinated answer exactly as a model would write it. */
	public static String turnAnswer(String chatResponse, String objective, String decisionType, String currency, String... changes) {
		return "{\"schemaVersion\":\"2.0\",\"chatResponse\":" + q(chatResponse) + ",\"decisionUnderstanding\":{\"objective\":"
				+ (objective == null ? "null" : q(objective)) + ",\"decisionType\":" + (decisionType == null ? "null" : q(decisionType))
				+ ",\"currency\":" + (currency == null ? "null" : q(currency)) + "},\"changes\":[" + String.join(",", changes)
				+ "],\"missingInformation\":[],\"ambiguities\":[],\"openConflicts\":[],\"clarificationQuestions\":[],\"readiness\":\"NEEDS_INFORMATION\"}";
	}

	public Reply handle(Recorded r) {
		if (!r.path().endsWith("/chat/completions")) {
			return Reply.json(200, "{\"data\":[{\"id\":\"fake-model\"},{\"id\":\"text-embedding-fake\"}]}");
		}
		String system = systemPromptOf(r.body());
		Task task = taskOf(system);
		synchronized (this) {
			seen.add(new Seen(task, system, lastUserMessageOf(r.body()), r.body()));
		}
		return switch (task) {
			case TURN -> composeTurn(r.body());
			case REPLY -> reply.apply(r.body());
			case EXTRACT -> extract.apply(r.body());
			case PLAN -> plan.apply(r.body());
			case EXPLAIN -> explain.apply(r.body());
			default -> Reply.chat("OK");
		};
	}

	/** The task a request is for. It is read from the system prompt only, so text typed by a user can never change it. */
	public static Task taskOf(String systemPrompt) {
		if (systemPrompt.contains("# Task: understand and reply")) return Task.TURN;
		if (systemPrompt.contains("# Task: reply to the user")) return Task.REPLY;
		if (systemPrompt.contains("# Task: extract decision data")) return Task.EXTRACT;
		if (systemPrompt.contains("# Task: plan an analysis")) return Task.PLAN;
		if (systemPrompt.contains("# Task: explain verified results")) return Task.EXPLAIN;
		return Task.OTHER;
	}

	public synchronized List<Seen> seen() { return new ArrayList<>(seen); }

	public synchronized List<Seen> seen(Task task) { return seen.stream().filter(s -> s.task() == task).toList(); }

	public synchronized int count(Task task) { return (int) seen.stream().filter(s -> s.task() == task).count(); }

	/** Forgets what was seen and what was scripted: every task answers as it does by default (a reply of "OK", an extraction that finds nothing). */
	public synchronized void clear() {
		seen.clear();
		turn = null;
		reply = body -> Reply.chat("OK");
		extract = body -> Reply.chat(NOTHING);
		plan = body -> Reply.chat("{}");
		explain = body -> Reply.chat("{}");
	}

	/** Forgets only what was seen, keeping the scripted answers (for a test that scripts first and then looks at one request). */
	public synchronized void forgetSeen() {
		seen.clear();
	}

	private static String systemPromptOf(String body) {
		try {
			var node = tools.jackson.databind.json.JsonMapper.builder().build().readTree(body);
			return node.path("messages").path(0).path("content").asString("");
		}
		catch (RuntimeException e) {
			return "";
		}
	}

	private static String lastUserMessageOf(String body) {
		try {
			var messages = tools.jackson.databind.json.JsonMapper.builder().build().readTree(body).path("messages");
			return messages.path(messages.size() - 1).path("content").asString("");
		}
		catch (RuntimeException e) {
			return "";
		}
	}

	/* ---------- JSON builders for scripted extraction answers ---------- */

	/** The answer of the extraction task with the given changes (built with {@link #change}, {@link #setSheet} and friends). */
	public static String extraction(String... changes) {
		return extractionWith(null, null, changes);
	}

	public static String extractionWith(String objective, String decisionType, String... changes) {
		return "{\"schemaVersion\":\"1.0\",\"objective\":" + (objective == null ? "null" : q(objective)) + ",\"decisionType\":"
				+ (decisionType == null ? "null" : q(decisionType)) + ",\"changes\":[" + String.join(",", changes)
				+ "],\"ambiguities\":[],\"openQuestions\":[]}";
	}

	/** One raw change exactly as a model would write it. {@code valueJson} is JSON ("3200", "\"2027-06-30\"", "null"). */
	public static String change(String scope, String item, String field, String action, String valueJson, String period, String certainty,
			boolean isCorrection, String evidence) {
		return "{\"scope\":" + q(scope) + ",\"item\":" + (item == null ? "null" : q(item)) + ",\"field\":" + (field == null ? "null" : q(field))
				+ ",\"action\":" + q(action) + ",\"value\":" + valueJson + ",\"period\":" + (period == null ? "null" : q(period))
				+ ",\"certainty\":" + q(certainty) + ",\"isCorrection\":" + isCorrection + ",\"evidence\":" + q(evidence) + "}";
	}

	/** A stated figure of the whole decision (monthly money, hours per week). */
	public static String setSheet(String field, String value, String evidence) {
		return change("SHEET", null, field, "SET", value, "MONTH", "CONFIRMED", false, evidence);
	}

	/** A stated figure of the whole decision whose amount was given per another period (WEEK or YEAR). */
	public static String setSheetPer(String field, String value, String period, String evidence) {
		return change("SHEET", null, field, "SET", value, period, "CONFIRMED", false, evidence);
	}

	public static String estimateSheet(String field, String value, String evidence) {
		return change("SHEET", null, field, "SET", value, "MONTH", "ESTIMATE", false, evidence);
	}

	/** A correction of a figure of the whole decision ("actually it is 3500"). */
	public static String correctSheet(String field, String value, String evidence) {
		return change("SHEET", null, field, "SET", value, "MONTH", "CONFIRMED", true, evidence);
	}

	/** A figure of one item (a goal, a commitment, a risk, an alternative). */
	public static String setItem(String scope, String item, String field, String value, String evidence) {
		return change(scope, item, field, "SET", value, null, "CONFIRMED", false, evidence);
	}

	public static String addItem(String scope, String item, String evidence) {
		return change(scope, item, null, "ADD_ITEM", "null", null, "CONFIRMED", false, evidence);
	}

	public static String markUnknown(String scope, String item, String field, String evidence) {
		return change(scope, item, field, "MARK_UNKNOWN", "null", null, "CONFIRMED", false, evidence);
	}

	/* ---------- JSON builders for scripted plans and explanations ---------- */

	public static String planOf(String capability, String... steps) {
		return "{\"schemaVersion\":\"1.0\",\"intent\":\"test\",\"capability\":" + q(capability) + ",\"steps\":[" + String.join(",", steps)
				+ "],\"assumptions\":[\"scripted\"],\"missingInformation\":[],\"clarification\":null,\"expectedOutputs\":[]}";
	}

	public static String step(String tool, String argsJson) {
		return "{\"tool\":" + q(tool) + ",\"args\":" + argsJson + "}";
	}

	public static String narrative(String summary, String... findings) {
		List<String> quoted = new ArrayList<>();
		for (String f : findings) quoted.add(q(f));
		return "{\"summary\":" + q(summary) + ",\"keyFindings\":[" + String.join(",", quoted)
				+ "],\"recommendations\":[],\"assumptions\":[],\"limitations\":[],\"followUpQuestions\":[]}";
	}

	private static String q(String s) {
		return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(s);
	}
}
