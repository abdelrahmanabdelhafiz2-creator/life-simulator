package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ProviderUsage;
import com.novaris.lifesimulator.dto.agent.AgentDtos.TurnResponse;
import com.novaris.lifesimulator.dto.agent.AgentDtos.TurnUnderstanding;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.entity.AgentMessage;
import com.novaris.lifesimulator.entity.AgentTask;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AgentTaskRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;
import com.novaris.lifesimulator.service.agent.ExtractionParser.ParsedExtraction;
import com.novaris.lifesimulator.service.agent.ExtractionParser.ParsedTurn;
import com.novaris.lifesimulator.service.ai.AiGateway;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmErrors;
import com.novaris.lifesimulator.service.ai.LlmException;
import com.novaris.lifesimulator.service.decision.DecisionInputService;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

import tools.jackson.databind.JsonNode;

/**
 * Answers one user message: the work of one {@link AgentTask}. One coordinated model request per message produces the
 * visible reply and the structured changes together (schema 2.0); an unusable answer gets one repair request. The
 * changes go through the same validation as every extraction (catalogue, bounds, grounding in the user's own words,
 * period guard, conflicts) and are applied together with the stored reply in ONE transaction that first locks the task
 * row: a repeated delivery, a second worker or a retry of a task that already completed applies nothing twice.
 *
 * <p>The worker runs outside any HTTP request, so it acts as the task's owner explicitly (the security context is set
 * from the owner's account and cleared afterwards). A failure stores the error on the task and on the extraction run;
 * the user's message is never lost and nothing half-done is applied.
 */
@Component
public class AgentTurnProcessor {

	private static final Logger log = LoggerFactory.getLogger(AgentTurnProcessor.class);
	static final int WINDOW_MESSAGES = 12;
	private static final int MAX_STORED_ANSWER = 20_000;

	private final AgentTaskRepository tasks;
	private final ConversationService conversations;
	private final ExtractionService extraction;
	private final DecisionInputService decisionInputs;
	private final MasterPromptManager prompts;
	private final AiGateway gateway;
	private final ExtractionParser parser;
	private final UserRepository users;
	private final Clock clock;
	private final TransactionTemplate tx;
	private final long leaseSeconds;

	public AgentTurnProcessor(AgentTaskRepository tasks, ConversationService conversations, ExtractionService extraction,
			DecisionInputService decisionInputs, MasterPromptManager prompts, AiGateway gateway, ExtractionParser parser, UserRepository users,
			Clock clock, PlatformTransactionManager tm, @Value("${lifesimulator.agent.task-lease-seconds:1900}") long leaseSeconds) {
		this.tasks = tasks;
		this.conversations = conversations;
		this.extraction = extraction;
		this.decisionInputs = decisionInputs;
		this.prompts = prompts;
		this.gateway = gateway;
		this.parser = parser;
		this.users = users;
		this.clock = clock;
		this.tx = new TransactionTemplate(tm);
		this.leaseSeconds = Math.max(60, leaseSeconds);
	}

	/** Claims and processes a task. Returns quietly when the task is finished or another worker holds it. */
	public void process(UUID taskId) {
		AgentTask claimed = tx.execute(status -> {
			AgentTask t = tasks.findByIdForUpdate(taskId).orElse(null);
			if (t == null || AgentTask.COMPLETED.equals(t.getStatus()) || AgentTask.FAILED.equals(t.getStatus())) {
				return null;
			}
			Instant now = Instant.now(clock);
			if (AgentTask.PROCESSING.equals(t.getStatus()) && t.getLeaseUntil() != null && t.getLeaseUntil().isAfter(now)) {
				return null; // another worker holds it
			}
			t.setStatus(AgentTask.PROCESSING);
			t.setAttempts(t.getAttempts() + 1);
			t.setStartedAt(now);
			t.setLeaseUntil(now.plusSeconds(leaseSeconds));
			t.setErrorCode(null);
			t.setErrorMessage(null);
			t.setErrorStatus(null);
			return tasks.saveAndFlush(t);
		});
		if (claimed == null) {
			return;
		}
		SecurityContext previous = SecurityContextHolder.getContext();
		try {
			SecurityContext ctx = SecurityContextHolder.createEmptyContext();
			String email = users.findById(claimed.getOwnerUserId()).orElseThrow().getEmail();
			ctx.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(email, null, List.of()));
			SecurityContextHolder.setContext(ctx);
			run(claimed);
		}
		catch (RuntimeException e) {
			log.warn("agent_task_failed task={} error={}", taskId, e.getClass().getSimpleName());
			ApiException api = e instanceof ApiException a ? a : null;
			try {
				extraction.markFailed(claimed.getConversationId(), claimed.getUserMessageId(), api == null ? "AGENT_TASK_ERROR" : api.getCode(),
						"The message could not be processed, so nothing from it was recorded yet.");
			}
			catch (RuntimeException ignored) {
				// the task failure below is what the user sees
			}
			fail(taskId, api == null ? 500 : api.getStatus().value(), api == null ? "AGENT_TASK_ERROR" : api.getCode(),
					api == null ? "The answer could not be completed because of a server error. What you wrote is kept; you can retry." : api.getMessage());
		}
		finally {
			SecurityContextHolder.setContext(previous);
		}
	}

	private void run(AgentTask task) {
		UUID conversationId = task.getConversationId();
		UUID messageId = task.getUserMessageId();
		UUID userId = task.getOwnerUserId();
		extraction.begin(conversationId, messageId);
		DomainConfiguration domain = decisionInputs.domainOf(conversationId);
		SnapshotView snapshot = decisionInputs.snapshot(conversationId);

		List<AgentMessage> window = conversations.upTo(conversationId, messageId, WINDOW_MESSAGES);
		List<LlmMessage> messages = new ArrayList<>();
		List<String> userTexts = new ArrayList<>();
		for (AgentMessage m : window) {
			messages.add("USER".equals(m.getRole()) ? LlmMessage.user(m.getContent()) : LlmMessage.assistant(m.getContent()));
			if ("USER".equals(m.getRole())) {
				userTexts.add(m.getContent());
			}
		}
		String latest = window.isEmpty() ? "" : window.get(window.size() - 1).getContent();
		List<AgentTask> earlier = tasks.findByConversationIdAndOwnerUserIdOrderByCreatedAtDesc(conversationId, userId, PageRequest.of(0, 10)).stream()
				.filter(t -> !t.getId().equals(task.getId()) && AgentTask.COMPLETED.equals(t.getStatus())).toList();
		MasterPromptManager.Layer layer = earlier.isEmpty() ? MasterPromptManager.Layer.FULL : MasterPromptManager.Layer.COMPACT;
		List<String> previousQuestions = earlier.isEmpty() ? List.of() : questionsOf(earlier.get(0));
		int unsynchronised = snapshot.sync().pending() + snapshot.sync().failed();
		// The message being answered is itself pending; it is not "not understood".
		unsynchronised = Math.max(0, unsynchronised - 1);
		String context = AgentJson.write(DecisionPromptContext.turnContext(snapshot, domain, LocalDate.now(clock), latest, previousQuestions,
				decisionInputs.history(conversationId), unsynchronised));
		String system = prompts.systemPrompt(MasterPromptManager.Task.TURN, domain, context, layer);

		AiGateway.Result result;
		ParsedTurn parsed = null;
		String salvagedReply = null;
		String invalidReason = null;
		try {
			result = gateway.generate(userId, new LlmRequest(system, messages, true, new BigDecimal("0.2"), null));
			try {
				parsed = parser.parseTurn(result.response().text());
			}
			catch (AgentOutputException bad) {
				log.info("agent_turn_repair task={} reason={}", task.getId(), bad.getMessage());
				List<LlmMessage> retry = new ArrayList<>(messages);
				String previousAnswer = result.response().text() == null ? "" : result.response().text();
				retry.add(LlmMessage.assistant(previousAnswer.length() > 1500 ? previousAnswer.substring(0, 1500) : previousAnswer));
				retry.add(LlmMessage.user("That answer was not usable: " + bad.getMessage()
						+ " Answer again with only the JSON object described in the task (schemaVersion \"2.0\" with a chatResponse)."));
				result = gateway.generate(userId, new LlmRequest(system, retry, true, new BigDecimal("0.2"), null));
				try {
					parsed = parser.parseTurn(result.response().text());
				}
				catch (AgentOutputException stillBad) {
					invalidReason = stillBad.getMessage();
					salvagedReply = salvage(result.response().text());
				}
			}
		}
		catch (LlmException e) {
			ApiException api = LlmErrors.toApi(e);
			extraction.markFailed(conversationId, messageId, api.getCode(), e.getMessage());
			fail(task.getId(), api.getStatus().value(), api.getCode(), e.getMessage());
			return;
		}
		if (parsed == null && salvagedReply == null) {
			boolean empty = invalidReason != null && invalidReason.contains("chatResponse");
			String msg = empty ? "The AI returned no text for its reply. What you wrote is kept and nothing was recorded from it; please try again."
					: "The AI answered twice in a form Life Simulator cannot use (" + invalidReason + "). What you wrote is kept and nothing was recorded from it; you can retry.";
			extraction.markFailed(conversationId, messageId, "EXTRACTION_INVALID_OUTPUT", msg);
			fail(task.getId(), 502, empty ? "AGENT_EMPTY_REPLY" : "AGENT_INVALID_OUTPUT", msg);
			return;
		}
		ProviderUsage usage = ResultInterpreter.usage(result);
		String label = result.providerLabel();
		ParsedTurn finalParsed = parsed;
		String finalSalvaged = salvagedReply;
		String finalInvalid = invalidReason;
		String rawAnswer = result.response().text();

		tx.executeWithoutResult(status -> {
			AgentTask locked = tasks.findByIdForUpdate(task.getId()).orElseThrow();
			if (AgentTask.COMPLETED.equals(locked.getStatus())) {
				return; // completed by another delivery: nothing is applied twice
			}
			ExtractionService.Outcome outcome;
			String reply;
			if (finalParsed != null) {
				outcome = extraction.applyParsed(conversationId, messageId, finalParsed.extraction(), usage, label, userTexts);
				reply = finalParsed.chatResponse();
			}
			else {
				// The model wrote a readable reply but no usable structure: the reply is shown, nothing is recorded from it,
				// and the message is marked "not understood yet" so it can be re-read later (Analyze now, Retry).
				outcome = extraction.markFailed(conversationId, messageId, "EXTRACTION_INVALID_OUTPUT",
						"The AI's answer had no usable structured part (" + finalInvalid + "), so nothing from this message was recorded yet.");
				reply = finalSalvaged;
			}
			SnapshotView after = decisionInputs.snapshot(conversationId);
			TurnUnderstanding understanding = understanding(finalParsed, after, layer);
			Map<String, Object> meta = new LinkedHashMap<>();
			meta.put("provider", usage);
			meta.put("extractionRunId", outcome.view().runId() == null ? null : outcome.view().runId().toString());
			meta.put("taskId", task.getId().toString());
			meta.put("promptLayer", layer.name());
			List<Map<String, Object>> questions = new ArrayList<>();
			for (MissingInfo mi : understanding.missingInformation()) {
				questions.add(Map.of("field", mi.field(), "severity", mi.severity(), "question", mi.question()));
			}
			meta.put("questions", questions);
			AgentMessage assistant = conversations.append(conversationId, "ASSISTANT", reply, AgentJson.write(meta));
			TurnResponse turn = new TurnResponse(conversationId, messageId, assistant.getId(), reply, usage, outcome.view(), outcome.usage(),
					after.version(), after.canAnalyze(), finalParsed == null ? List.of("The reply could not be read as structured data, so nothing was recorded from this message yet.") : List.of(),
					task.getId(), AgentTask.COMPLETED, understanding);
			Map<String, Object> stored = new LinkedHashMap<>();
			stored.put("answer", answerTree(rawAnswer));
			stored.put("turn", turn);
			locked.setStatus(AgentTask.COMPLETED);
			locked.setAssistantMessageId(assistant.getId());
			locked.setProviderLabel(label);
			locked.setPromptLayer(layer.name());
			locked.setResponseJson(AgentJson.write(stored));
			locked.setCompletedAt(Instant.now(clock));
			locked.setLeaseUntil(null);
			locked.setErrorCode(null);
			locked.setErrorMessage(null);
			locked.setErrorStatus(null);
			tasks.saveAndFlush(locked);
		});
		log.info("agent_turn task={} conversation={} layer={} provider={}", task.getId(), conversationId, layer, label);
	}

	private TurnUnderstanding understanding(ParsedTurn parsed, SnapshotView after, MasterPromptManager.Layer layer) {
		List<MissingInfo> missing = new ArrayList<>();
		// The backend's own contract decides what is missing; the model's list only adds wording for those fields.
		if (after.readiness() != null) {
			for (var r : after.readiness().missing()) {
				String reason = r.why();
				if (parsed != null) {
					for (var m : parsed.missing()) {
						if (r.key().equalsIgnoreCase(m.field()) && m.reason() != null) {
							reason = m.reason();
						}
					}
				}
				missing.add(new MissingInfo(r.key(), "REQUIRED", r.label() + ": " + reason));
			}
		}
		return new TurnUnderstanding(after.objective(), after.decisionType(), missing,
				parsed == null ? List.of() : parsed.extraction().ambiguities(),
				parsed == null ? List.of() : parsed.clarificationQuestions(),
				parsed == null ? null : parsed.readiness(),
				after.readiness() == null ? null : after.readiness().status(), layer.name());
	}

	/** The clarification questions of an earlier completed turn, so the next prompt does not ask them again. */
	static List<String> questionsOf(AgentTask t) {
		if (t.getResponseJson() == null) {
			return List.of();
		}
		try {
			JsonNode node = AgentJson.MAPPER.readTree(t.getResponseJson()).path("turn").path("understanding").path("clarificationQuestions");
			List<String> out = new ArrayList<>();
			node.forEach(q -> {
				if (q.isString() && out.size() < 5) {
					out.add(q.asString());
				}
			});
			return out;
		}
		catch (RuntimeException e) {
			return List.of();
		}
	}

	/** A plain-text answer that is clearly a reply (not broken JSON) is shown as it is; anything else is not. */
	static String salvage(String raw) {
		String text = LifeSimulatorAgent.cleanReply(raw);
		if (text.isBlank() || text.startsWith("{") || text.startsWith("[") || text.contains("\"schemaVersion\"") || text.contains("\"changes\"")) {
			return null;
		}
		return text;
	}

	private static JsonNode answerTree(String raw) {
		if (raw == null) {
			return null;
		}
		try {
			return AgentJson.parseObject(raw);
		}
		catch (RuntimeException e) {
			return AgentJson.MAPPER.createObjectNode().put("unparsedText", raw.length() > MAX_STORED_ANSWER ? raw.substring(0, MAX_STORED_ANSWER) : raw);
		}
	}

	/** Stores a failure on the task (nothing was applied). A task that completed meanwhile is left as it is. */
	void fail(UUID taskId, int httpStatus, String code, String message) {
		tx.executeWithoutResult(status -> {
			AgentTask t = tasks.findByIdForUpdate(taskId).orElse(null);
			if (t == null || AgentTask.COMPLETED.equals(t.getStatus())) {
				return;
			}
			t.setStatus(AgentTask.FAILED);
			t.setErrorStatus(httpStatus);
			t.setErrorCode(code == null ? "AGENT_TASK_ERROR" : code.length() > 40 ? code.substring(0, 40) : code);
			String m = message == null ? "The answer could not be completed." : message;
			t.setErrorMessage(m.length() > 480 ? m.substring(0, 480) : m);
			t.setLeaseUntil(null);
			t.setCompletedAt(Instant.now(clock));
			tasks.saveAndFlush(t);
		});
	}
}
