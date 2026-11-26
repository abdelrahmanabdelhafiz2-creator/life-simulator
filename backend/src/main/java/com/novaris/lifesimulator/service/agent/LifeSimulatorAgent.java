package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.agent.AgentDtos;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisResponse;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalyzeRequest;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ExtractionView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.NarrativeView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ProviderUsage;
import com.novaris.lifesimulator.dto.agent.AgentDtos.StepView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.TurnResponse;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionRequest;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;
import com.novaris.lifesimulator.entity.AgentConversation;
import com.novaris.lifesimulator.entity.AgentMessage;
import com.novaris.lifesimulator.entity.AnalysisRun;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.DecisionHistoryService;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;
import com.novaris.lifesimulator.service.agent.AgentOutputParser.ParsedPlan;
import com.novaris.lifesimulator.service.agent.AgentPlanValidator.ValidatedPlan;
import com.novaris.lifesimulator.service.agent.AgentTool.PlanRejectedException;
import com.novaris.lifesimulator.service.agent.AgentTool.StepOutcome;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.ai.AiGateway;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmErrors;
import com.novaris.lifesimulator.service.ai.LlmException;
import com.novaris.lifesimulator.service.decision.DecisionInputService;
import com.novaris.lifesimulator.service.decision.DecisionModelAssembler;
import com.novaris.lifesimulator.service.decision.EngineRequirements;
import com.novaris.lifesimulator.service.decision.SheetData;
import com.novaris.lifesimulator.service.simulation.CoverageAssessor;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;
import com.novaris.lifesimulator.service.simulation.KnownModel;
import com.novaris.lifesimulator.service.simulation.ModelAssembler;
import com.novaris.lifesimulator.service.simulation.ModelFingerprint;
import com.novaris.lifesimulator.service.simulation.SimulationEngine;

/**
 * The native LifeSimulatorAgent: the application-owned orchestrator. It owns the identity, the instructions, the
 * contract, the tools and the validation; the language model behind {@link AiGateway} only supplies understanding and
 * wording and can be replaced without touching any of this.
 *
 * <p>Two workflows:
 * <ol>
 * <li><b>Conversation turn</b>: handled by {@link AgentTaskService} and {@link AgentTurnProcessor}: the message is stored,
 * a durable task answers it with ONE coordinated model request (reply plus structured changes), and the changes are
 * validated and applied exactly once. No simulation runs on a chat message.</li>
 * <li><b>Analyze</b>: the engine input is built from the latest decision input (or, without a conversation, from the saved
 * plan), validated, executed deterministically for the figures that can be calculated, and stored with a fingerprint of
 * its inputs so it can be marked outdated when they change.</li>
 * </ol>
 * It is deliberately not transactional: a model call can take tens of seconds and must not hold a database connection.
 * Each step it calls commits on its own.
 */
@Service
public class LifeSimulatorAgent {

	private static final Logger log = LoggerFactory.getLogger(LifeSimulatorAgent.class);
	static final int REPLY_HISTORY_MESSAGES = 20;
	static final int ANALYSIS_RETRY_LIMIT = 3;

	private final AiGateway gateway;
	private final MasterPromptManager prompts;
	private final CapabilityContractService contract;
	private final AgentContextManager contexts;
	private final AgentOutputParser parser;
	private final AgentPlanValidator validator;
	private final AgentExecutionCoordinator executor;
	private final ResultInterpreter interpreter;
	private final DefaultPlanBuilder defaultPlans;
	private final DecisionPlanBuilder decisionPlans;
	private final ConversationService conversations;
	private final ExtractionService extraction;
	private final DecisionInputService decisionInputs;
	private final ModelAssembler assembler;
	private final DecisionHistoryService history;
	private final CurrentUserService currentUser;
	private final Clock clock;
	private final AgentTaskService tasks;

	public LifeSimulatorAgent(AiGateway gateway, MasterPromptManager prompts, CapabilityContractService contract, AgentContextManager contexts,
			AgentOutputParser parser, AgentPlanValidator validator, AgentExecutionCoordinator executor, ResultInterpreter interpreter,
			DefaultPlanBuilder defaultPlans, DecisionPlanBuilder decisionPlans, ConversationService conversations, ExtractionService extraction,
			DecisionInputService decisionInputs, ModelAssembler assembler, DecisionHistoryService history, CurrentUserService currentUser, Clock clock,
			AgentTaskService tasks) {
		this.tasks = tasks;
		this.gateway = gateway;
		this.prompts = prompts;
		this.contract = contract;
		this.contexts = contexts;
		this.parser = parser;
		this.validator = validator;
		this.executor = executor;
		this.interpreter = interpreter;
		this.defaultPlans = defaultPlans;
		this.decisionPlans = decisionPlans;
		this.conversations = conversations;
		this.extraction = extraction;
		this.decisionInputs = decisionInputs;
		this.assembler = assembler;
		this.history = history;
		this.currentUser = currentUser;
		this.clock = clock;
	}

	/* ============================ conversation turn ============================ */

	// A conversation turn is a durable background task: see AgentTaskService (submit, wait, retry, recovery) and
	// AgentTurnProcessor (one coordinated structured model request per message, applied exactly once).

	/** The reply is plain text: reasoning markers and stray fences are removed, nothing else is changed. */
	static String cleanReply(String raw) {
		if (raw == null) {
			return "";
		}
		String text = raw.replaceAll("(?s)<think>.*?</think>", "").replaceAll("(?s)<thinking>.*?</thinking>", "").trim();
		if (text.startsWith("```") && text.endsWith("```") && text.length() > 6) {
			text = text.substring(3, text.length() - 3).trim();
		}
		return text.length() > 4000 ? text.substring(0, 4000) : text;
	}

	/* ================================= analyze ================================= */

	public AnalysisResponse analyze(AnalyzeRequest request) {
		UUID userId = currentUser.requireUserId();
		// The same Analyze now click delivered twice (a double click, a retried request) gets the analysis already made.
		var already = history.runIdForClientRequest(request.clientRequestId());
		if (already.isPresent()) {
			return getAnalysis(already.get());
		}
		UUID entityId = request.entityId();
		UUID conversationId = request.conversationId();
		if (conversationId != null) {
			AgentConversation c = conversations.requireOwned(conversationId);
			if (entityId != null && !entityId.equals(c.getEntityId())) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "ENTITY_MISMATCH", "The conversation belongs to a different subject than the one requested.");
			}
			entityId = c.getEntityId();
		}
		DomainConfiguration subject = assembler.domainOf(entityId);
		LocalDate today = LocalDate.now(clock);
		boolean useAi = request.useAi() == null || request.useAi();
		boolean fromSheet = conversationId != null;
		List<String> warnings = new ArrayList<>();

		// What the analysis runs on: the latest decision input of the conversation, or the saved plan.
		SheetData sheet = null;
		DecisionModelAssembler.Assembled assembled = null;
		KnownModel known;
		SnapshotView usedSnapshot = null;
		boolean savingsContract = false;
		if (fromSheet) {
			boolean answering = tasks.activeTask(conversationId) != null && List.of("PENDING", "PROCESSING").contains(tasks.activeTask(conversationId).status());
			if (answering) {
				warnings.add("Your latest message is still being answered, so what it says may not be part of this analysis yet. Analyze again when the answer has arrived.");
			}
			else if (useAi) {
				// Messages whose reading failed earlier get another chance first (bounded: each is a provider request). Messages that
				// were understood are never read again: Analyze now works from the validated record.
				extraction.retryUnsynchronised(conversationId, ANALYSIS_RETRY_LIMIT);
			}
			sheet = decisionInputs.load(conversationId);
			assembled = DecisionModelAssembler.assemble(sheet, subject, today);
			known = assembled.known();
			SnapshotView snapshot = decisionInputs.snapshot(conversationId);
			usedSnapshot = snapshot;
			var readiness = snapshot.readiness();
			savingsContract = readiness != null && EngineRequirements.SAVINGS_GOAL.equals(readiness.contract());
			boolean builtByUser = request.steps() != null && !request.steps().isEmpty();
			if (!builtByUser && readiness != null && "NEEDS_INFORMATION".equals(readiness.status())) {
				// The engine operation this decision needs cannot run on what is recorded: refuse instead of running it on guesses.
				throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ANALYSIS_INPUTS_MISSING", readiness.message())
						.with("missing", readiness.missing()).with("readiness", readiness);
			}
			int unsynchronised = snapshot.sync().pending() + snapshot.sync().failed();
			if (unsynchronised > 0) {
				warnings.add(unsynchronised + " message(s) could not be understood yet, so what they said is not part of this analysis. You can retry them in the chat or add the figures in the decision input table.");
			}
			if (!snapshot.conflicts().isEmpty()) {
				warnings.add(snapshot.conflicts().size() + " statement(s) disagree with the recorded decision inputs and were not applied; this analysis uses the recorded values.");
			}
		}
		else {
			known = assembler.assembleKnown(entityId);
		}
		String objective = resolveObjective(request.objective(), sheet);
		UUID decisionId = request.decisionId();
		if (decisionId != null) {
			history.detail(decisionId); // 404 for a decision that is not the caller's
		}
		else if (request.decisionTitle() != null && !request.decisionTitle().isBlank()) {
			decisionId = history.create(new DecisionRequest(request.decisionTitle(), objective, entityId)).id();
		}
		com.novaris.lifesimulator.service.simulation.SimulationModel model = known.model();

		ProviderUsage planUsage = ProviderUsage.none(useAi ? "No AI plan was produced." : "AI was not requested; the standard analysis plan was used.");
		String planSource = "DETERMINISTIC_DEFAULT";
		ValidatedPlan validated = null;
		boolean providerDown = false;

		if (request.steps() != null && !request.steps().isEmpty()) {
			// An analysis the user built: validated like any plan, never sent to a model for planning.
			AgentPlan manual = new AgentPlan(AgentDtos.SCHEMA_VERSION, "Analysis built by you", manualCapability(request.steps()), request.steps(),
					List.of("You chose these analyses and their settings yourself; no AI planned them."), List.of(), null, List.of());
			try {
				validated = validator.validate(manual, subject, today);
			}
			catch (PlanRejectedException rejected) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ANALYSIS_PLAN", String.join(" ", rejected.reasons()));
			}
			planSource = "DIRECT";
			planUsage = ProviderUsage.none("You built this analysis yourself; no AI planned it.");
		}
		else if (fromSheet) {
			// The plan follows from the recorded facts. No model plans anything, so nothing here can be invented.
			try {
				validated = validator.validate(decisionPlans.build(assembled, objective), subject, today);
				planSource = "DECISION_INPUT";
				planUsage = ProviderUsage.none("The analysis plan was built from your recorded decision inputs; no AI planned it.");
			}
			catch (PlanRejectedException rejected) {
				// A plan built from validated values should always be valid; if not, fall back to the standard plan and say so.
				log.warn("decision_plan_rejected reasons={}", rejected.reasons());
				warnings.add("The plan built from your decision inputs was rejected by validation (" + String.join(" ", rejected.reasons()) + "). The standard analysis plan was used instead.");
			}
		}
		else if (useAi) {
			try {
				Map<String, Object> extra = new LinkedHashMap<>();
				extra.put("unknownInputs", CoverageAssessor.assess(model, known.knowledge()).unknownInputs());
				AgentContextManager.Context context = contexts.analysisContext(entityId, null, extra);
				String system = prompts.systemPrompt(MasterPromptManager.Task.ANALYSIS_PLAN, subject, context.json());
				List<LlmMessage> messages = new ArrayList<>();
				messages.add(LlmMessage.user("Objective: " + objective));
				Called<ParsedPlan> called = callJson(userId, system, messages, parser::parsePlan);
				planUsage = ResultInterpreter.usage(called.result());
				warnings.addAll(called.value().warnings());
				try {
					validated = validator.validate(called.value().plan(), subject, today);
					planSource = "AI";
				}
				catch (PlanRejectedException rejected) {
					warnings.add("The AI plan was rejected by Life Simulator's validation (" + String.join(" ", rejected.reasons())
							+ "). The standard analysis plan was used instead; nothing from the rejected plan was run.");
				}
			}
			catch (LlmException e) {
				providerDown = true;
				planUsage = ProviderUsage.none("The AI provider could not be used: " + e.getMessage());
				warnings.add("The AI provider could not plan this analysis (" + e.getMessage() + "). The standard analysis plan was used; no AI took part.");
			}
			catch (AgentOutputException e) {
				warnings.add("The AI plan could not be read (" + e.getMessage() + "). The standard analysis plan was used instead.");
			}
		}
		if (validated == null) {
			AgentPlan fallback = defaultPlans.build(objective, model, known.knowledge());
			try {
				validated = validator.validate(fallback, subject, today);
			}
			catch (PlanRejectedException e) {
				// The default plan only uses registered tools with fixed arguments; failing here is a programming error.
				log.error("agent_default_plan_invalid reasons={}", e.reasons());
				throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected server error occurred.");
			}
		}

		AgentExecutionCoordinator.Execution execution = executor.execute(validated, known, entityId, userId, today, objective);
		List<StepOutcome> steps = execution.steps();

		DataCoverage coverage = CoverageAssessor.assess(model, known.knowledge());
		List<String> assumptions = new ArrayList<>(validated.plan().assumptions());
		ResultInterpreter.Interpretation interpretation = interpreter.interpret(userId, useAi && !providerDown, objective, subject, steps,
				assumptions, validated.missing(), warnings);
		ProviderUsage usage = interpretation.usage().providerUsed() ? interpretation.usage() : planUsage;
		NarrativeView narrative = interpretation.narrative();

		boolean anyNotCompleted = steps.stream().anyMatch(s -> s.status() != StepOutcome.Status.COMPLETED);
		boolean savings = savingsContract;
		boolean coreIncomplete = coverage.metrics().stream()
				.anyMatch(m -> (savings ? isSavingsCore(m.key()) : isCore(m.key())) && !CoverageAssessor.AVAILABLE.equals(m.status()));
		String status = validated.clarification() != null && !validated.clarification().isBlank() ? "NEEDS_CLARIFICATION"
				: anyNotCompleted || coreIncomplete ? "PARTIAL" : "COMPLETED";
		List<StepView> stepViews = steps.stream().map(s -> new StepView(s.tool(), s.capability().name(), s.status().name(), s.message(), s.data())).toList();
		var scenarios = assembled == null ? List.<SimulationEngine.Scenario>of() : assembled.scenarios();
		String modelHash = assembled != null ? assembled.fingerprint() : ModelFingerprint.of(known, scenarios, null, null);
		UUID sheetId = sheet == null ? null : sheet.header().id();
		Long sheetVersion = sheet == null ? null : sheet.header().version();

		AnalysisResponse draft = new AnalysisResponse(null, decisionId, null, entityId, subject.name(), model.name(), objective, status,
				validated.capability().name(), planSource, usage, AgentJson.tree(validated.plan()), stepViews, narrative, assumptions,
				validated.missing(), validated.clarification(), warnings, SimulationEngine.VERSION, prompts.version(), contract.version(), null,
				coverage, sheetId, sheetVersion, false, null);

		AnalysisRun run = new AnalysisRun();
		run.setEntityId(entityId);
		run.setObjective(objective);
		run.setCapability(validated.capability().name());
		run.setPlanSource(planSource);
		run.setProviderLabel(usage.providerUsed() ? usage.source() + ":" + usage.providerType() + ":" + usage.model() : null);
		run.setEngineVersion(SimulationEngine.VERSION);
		run.setInputHash(sha256(AgentJson.write(model) + "|" + AgentJson.write(known.knowledge()) + "|" + AgentJson.write(validated.plan()) + "|" + SimulationEngine.VERSION));
		run.setModelHash(modelHash);
		run.setDecisionInputId(sheetId);
		run.setDecisionInputVersion(sheetVersion);
		run.setPlanJson(AgentJson.write(validated.plan()));
		run.setResultsJson(AgentJson.write(draft));
		run.setNarrativeJson(AgentJson.write(narrative));
		run.setInputSnapshotJson(usedSnapshot == null ? null : AgentJson.write(usedSnapshot));
		run.setClientRequestId(request.clientRequestId());
		AnalysisRun saved;
		try {
			saved = history.saveRun(run, decisionId);
		}
		catch (org.springframework.dao.DataIntegrityViolationException race) {
			// The same click arrived twice at the same moment: the first analysis is the answer.
			var first = history.runIdForClientRequest(request.clientRequestId());
			if (first.isPresent()) {
				return getAnalysis(first.get());
			}
			throw race;
		}
		return withIdentity(draft, saved, false, null);
	}

	/** A savings goal is complete when the money figures are; time figures are not part of its contract. */
	private static boolean isSavingsCore(String key) {
		return switch (key) {
			case "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE" -> true;
			default -> false;
		};
	}

	/** The figures that make up the picture of a plan; if one of them cannot be fully calculated the analysis is PARTIAL. */
	private static boolean isCore(String key) {
		return switch (key) {
			case "WEEKLY_TIME_AVAILABLE", "WEEKLY_TIME_REQUIRED", "WEEKLY_TIME_BALANCE", "MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE" -> true;
			default -> false;
		};
	}

	/** What the analysis is about: what the user typed, else the decision objective on the sheet, else a plain label. Never the last chat message by default. */
	static String resolveObjective(String requested, SheetData sheet) {
		if (requested != null && !requested.isBlank()) {
			return requested.trim();
		}
		if (sheet != null && sheet.header().objective() != null && !sheet.header().objective().isBlank()) {
			return sheet.header().objective().trim();
		}
		return "Analysis of what is recorded";
	}

	/** The capability a user-built analysis is filed under: that of its most specific step. Only a label; every step is validated on its own. */
	private static String manualCapability(List<AgentDtos.PlanStep> steps) {
		for (AgentDtos.PlanStep step : steps) {
			String tool = step.tool() == null ? "" : step.tool();
			switch (tool) {
				case "compare_alternatives": return CapabilityId.ADVANCED_DECISION_INTELLIGENCE.name();
				case "project_trajectory": return CapabilityId.LONG_TERM_TRAJECTORY_SIMULATION.name();
				case "analyze_risk": return CapabilityId.RISK_UNCERTAINTY_ANALYSIS.name();
				case "prioritize_goals": return CapabilityId.GOAL_OPTIMIZATION_PRIORITIZATION.name();
				case "run_simulation": return CapabilityId.PERSONAL_DECISION_SIMULATION.name();
				default: break;
			}
		}
		return CapabilityId.PERSONAL_DECISION_SIMULATION.name();
	}

	/** A stored analysis exactly as it was produced (never recomputed), plus whether its inputs have changed since. */
	public AnalysisResponse getAnalysis(UUID analysisId) {
		AnalysisRun run = history.getRun(analysisId);
		AnalysisResponse stored = AgentJson.MAPPER.readValue(run.getResultsJson(), AnalysisResponse.class);
		Boolean stale = null;
		String reason = null;
		if (run.getModelHash() != null) {
			try {
				String current = currentFingerprint(run);
				if (current != null) {
					stale = !current.equals(run.getModelHash());
					reason = stale ? (run.getDecisionInputId() != null
							? "The decision inputs changed after this analysis ran. Analyze again to use the current ones."
							: "Your saved plan changed after this analysis ran. Analyze again to use the current data.") : null;
				}
			}
			catch (RuntimeException e) {
				log.debug("stale_check_failed analysis={} error={}", analysisId, e.getClass().getSimpleName());
			}
		}
		return withIdentity(stored, run, stale, reason);
	}

	/** The fingerprint of what the analysis would run on now, or null when that cannot be told (for example the sheet was deleted). */
	private String currentFingerprint(AnalysisRun run) {
		DomainConfiguration subject = assembler.domainOf(run.getEntityId());
		if (run.getDecisionInputId() != null) {
			SheetData sheet = decisionInputs.loadSheet(run.getDecisionInputId()).orElse(null);
			if (sheet == null) {
				return null;
			}
			DecisionModelAssembler.Assembled a = DecisionModelAssembler.assemble(sheet, subject, LocalDate.now(clock));
			return a.fingerprint();
		}
		if ("DECISION_INPUT".equals(run.getPlanSource())) {
			return null;
		}
		return ModelFingerprint.of(assembler.assembleKnown(run.getEntityId()), List.of(), null, null);
	}

	private static AnalysisResponse withIdentity(AnalysisResponse r, AnalysisRun run, Boolean stale, String staleReason) {
		return new AnalysisResponse(run.getId(), run.getDecisionId(), run.getDecisionId() == null ? null : run.getVersion(), run.getEntityId(),
				r.entityKind(), r.entityName(), r.objective(), r.status(), r.capability(), r.planSource(), r.provider(), r.plan(), r.steps(),
				r.narrative(), r.assumptions(), r.missingInformation(), r.clarification(), r.warnings(), r.engineVersion(), r.promptVersion(),
				r.contractVersion(), run.getCreatedAt(), r.coverage(), run.getDecisionInputId(), run.getDecisionInputVersion(), stale, staleReason);
	}

	/* ================================ helpers ================================= */

	private record Called<T>(T value, AiGateway.Result result) {
	}

	/**
	 * Calls the model and parses its answer. A first answer that cannot be parsed gets exactly one repair attempt that
	 * states what was wrong; a second failure is reported to the caller.
	 */
	private <T> Called<T> callJson(UUID userId, String system, List<LlmMessage> messages, Function<String, T> parse) {
		AiGateway.Result first = gateway.generate(userId, new LlmRequest(system, messages, true, new BigDecimal("0.2"), null));
		try {
			return new Called<>(parse.apply(first.response().text()), first);
		}
		catch (AgentOutputException bad) {
			log.info("agent_output_repair reason={}", bad.getMessage());
			List<LlmMessage> retry = new ArrayList<>(messages);
			String previous = first.response().text();
			retry.add(LlmMessage.assistant(previous.length() > 1500 ? previous.substring(0, 1500) : previous));
			retry.add(LlmMessage.user("That answer was not usable: " + bad.getMessage() + " Answer again with only the JSON object described in the task."));
			AiGateway.Result second = gateway.generate(userId, new LlmRequest(system, retry, true, new BigDecimal("0.2"), null));
			return new Called<>(parse.apply(second.response().text()), second);
		}
	}

	private static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
