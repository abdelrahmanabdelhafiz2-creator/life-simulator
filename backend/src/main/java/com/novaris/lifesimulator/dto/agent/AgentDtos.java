package com.novaris.lifesimulator.dto.agent;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import tools.jackson.databind.JsonNode;

/**
 * Wire shapes of the LifeSimulatorAgent. The first group is what the model is asked to produce (parsed strictly and
 * validated by the backend before anything happens); the second group is the HTTP API.
 */
public final class AgentDtos {

	private AgentDtos() {
	}

	/* ================= model-facing structured outputs ================= */

	public static final String SCHEMA_VERSION = "1.0";

	/** The longest free text the Agent accepts: one chat message and one analysis objective share this single limit. */
	public static final int MAX_TEXT_LENGTH = 4000;

	/** What the Agent still needs to know. severity: REQUIRED (blocks one operation), OPTIONAL, QUALITY (only sharpens the result). */
	public record MissingInfo(String field, String severity, String question) {
	}

	/** A data change the model proposes. {@code fields} is validated per {@code op} by the backend; it is never trusted. */
	public record OperationProposal(String op, String certainty, String evidence, JsonNode fields) {
	}

	/** The model's answer to one conversation turn. */
	public record AgentTurn(String schemaVersion, String reply, List<OperationProposal> operations, List<MissingInfo> questions,
			Boolean readyToAnalyze) {
	}

	public record PlanStep(String tool, JsonNode args) {
	}

	/** The model's plan for an analysis: which registered tools to run, with which arguments. Nothing else is executable. */
	public record AgentPlan(String schemaVersion, String intent, String capability, List<PlanStep> steps, List<String> assumptions,
			List<MissingInfo> missingInformation, String clarification, List<String> expectedOutputs) {
	}

	public record AnalysisNarrative(String summary, List<String> keyFindings, List<String> recommendations, List<String> assumptions,
			List<String> limitations, List<String> followUpQuestions) {
	}

	/* ================= API ================= */

	public record ConversationRequest(UUID entityId, @Size(max = 200) String title) {
	}

	public record ConversationResponse(UUID id, UUID entityId, String title, Instant createdAt, Instant updatedAt, long messageCount,
			String masterPromptVersion) {
	}

	/**
	 * {@code clientRequestId}: an id the browser generates once per message. Sending the same message again with the same id
	 * (a retry after a dropped connection) returns the task already created instead of storing the message twice.
	 */
	public record MessageRequest(@NotBlank @Size(max = MAX_TEXT_LENGTH) String message, UUID clientRequestId) {

		public MessageRequest(String message) {
			this(message, null);
		}
	}

	/**
	 * The durable task that answers one user message. status: PENDING, PROCESSING, COMPLETED or FAILED. {@code turn} is the
	 * answer once COMPLETED. A FAILED task applied nothing; {@code retryable} says whether retrying it can help.
	 */
	public record TaskView(
			UUID taskId,
			UUID conversationId,
			UUID userMessageId,
			String status,
			int attempts,
			String errorCode,
			String errorMessage,
			boolean retryable,
			Instant createdAt,
			Instant startedAt,
			Instant completedAt,
			TurnResponse turn) {
	}

	public record OperationView(UUID id, String opType, String status, String certainty, String summary, String resultRef,
			String message, Instant createdAt, Instant resolvedAt) {
	}

	/**
	 * What the structured extraction of one user message did. status: PENDING (not finished), APPLIED, NO_CHANGE (the message
	 * held nothing new) or FAILED (nothing from this message is saved yet; it can be retried).
	 */
	public record ExtractionView(
			UUID runId,
			UUID messageId,
			String status,
			int attempts,
			int changesApplied,
			int conflictsOpened,
			int rejectedCount,
			String errorCode,
			String errorMessage,
			List<String> summaries,
			List<String> rejected,
			List<String> notes) {
	}

	/** {@code operations} and {@code questions} hold only what older conversations stored; new messages never carry operations. */
	public record MessageView(UUID id, String role, String content, Instant createdAt, List<OperationView> operations,
			List<MissingInfo> questions, ExtractionView extraction) {
	}

	/** {@code activeTask}: the task still answering a message (PENDING or PROCESSING), or the latest FAILED one; null otherwise. */
	public record ConversationDetail(ConversationResponse conversation, List<MessageView> messages, List<OperationView> pendingOperations,
			TaskView activeTask) {

		public ConversationDetail(ConversationResponse conversation, List<MessageView> messages, List<OperationView> pendingOperations) {
			this(conversation, messages, pendingOperations, null);
		}
	}

	/** Which provider actually produced an answer. {@code providerUsed=false} means only deterministic code ran. */
	public record ProviderUsage(boolean providerUsed, String source, String providerType, String model, boolean fallbackUsed,
			String fallbackReason, String statusMessage) {
		public static ProviderUsage none(String statusMessage) {
			return new ProviderUsage(false, null, null, null, false, null, statusMessage);
		}
	}

	/**
	 * One user message answered. {@code reply} is the visible chat answer; {@code extraction} is the separate, structured
	 * update of the decision input that the same message caused (never displayed as chat). {@code provider} says who wrote
	 * the reply; {@code extractionProvider} who did the extraction.
	 */
	public record TurnResponse(
			UUID conversationId,
			UUID userMessageId,
			UUID assistantMessageId,
			String reply,
			ProviderUsage provider,
			ExtractionView extraction,
			ProviderUsage extractionProvider,
			long decisionInputVersion,
			boolean canAnalyze,
			List<String> warnings,
			UUID taskId,
			String taskStatus,
			TurnUnderstanding understanding) {

		public TurnResponse(UUID conversationId, UUID userMessageId, UUID assistantMessageId, String reply, ProviderUsage provider,
				ExtractionView extraction, ProviderUsage extractionProvider, long decisionInputVersion, boolean canAnalyze, List<String> warnings) {
			this(conversationId, userMessageId, assistantMessageId, reply, provider, extraction, extractionProvider, decisionInputVersion, canAnalyze,
					warnings, null, null, null);
		}
	}

	/**
	 * What the model understood in the coordinated answer, after validation. Advisory: the authoritative state is the
	 * decision input and its {@code readiness}. {@code modelReadiness} is what the model said (NEEDS_INFORMATION,
	 * NEEDS_CLARIFICATION, READY_FOR_VALIDATION); {@code readiness} is what the backend computed from the engine contract.
	 */
	public record TurnUnderstanding(
			String objective,
			String decisionType,
			List<MissingInfo> missingInformation,
			List<String> ambiguities,
			List<String> clarificationQuestions,
			String modelReadiness,
			String readiness,
			String promptLayer) {
	}

	public record AnalyzeRequest(
			UUID conversationId,
			UUID entityId,
			@Size(max = MAX_TEXT_LENGTH) String objective,
			UUID decisionId,
			@Size(max = 200) String decisionTitle,
			Boolean useAi,
			/*
			 * An analysis the user built themselves (the Decision Lab's builder): the same steps an AI plan may contain,
			 * validated by exactly the same rules. When present no model is asked to plan; {@code useAi} then only
			 * decides whether the explanation is worded by an AI (verified against the results) or written by rules.
			 */
			@Size(max = 12) List<PlanStep> steps,
			/* An id the browser generates once per click: a repeated request with the same id returns the analysis already made. */
			UUID clientRequestId) {

		public AnalyzeRequest(UUID conversationId, UUID entityId, String objective, UUID decisionId, String decisionTitle, Boolean useAi,
				List<PlanStep> steps) {
			this(conversationId, entityId, objective, decisionId, decisionTitle, useAi, steps, null);
		}
	}

	public record StepView(String tool, String capability, String status, String message, JsonNode data) {
	}

	public record NarrativeView(String source, AnalysisNarrative content, String note) {
	}

	/**
	 * status: COMPLETED (every step ran), PARTIAL (some steps could not run, see {@code steps}) or NEEDS_CLARIFICATION
	 * (a required input is missing for at least one step; the rest still ran).
	 */
	public record AnalysisResponse(
			UUID analysisId,
			UUID decisionId,
			Integer version,
			UUID entityId,
			String entityKind,
			String entityName,
			String objective,
			String status,
			String capability,
			String planSource,
			ProviderUsage provider,
			JsonNode plan,
			List<StepView> steps,
			NarrativeView narrative,
			List<String> assumptions,
			List<MissingInfo> missingInformation,
			String clarification,
			List<String> warnings,
			String engineVersion,
			String promptVersion,
			String contractVersion,
			Instant createdAt,
			/* What could and could not be calculated from what was supplied (null for analyses stored before this existed). */
			DataCoverage coverage,
			/* The decision sheet this analysis was made from, and the sheet version it read; null when it used the saved plan. */
			UUID decisionInputId,
			Long decisionInputVersion,
			/* True when the inputs it ran on have changed since; null when that cannot be told (older analyses). */
			Boolean stale,
			String staleReason) {
	}

	public record AnalysisSummary(UUID id, UUID decisionId, Integer version, UUID entityId, String objective, String capability,
			String planSource, String providerLabel, String engineVersion, Instant createdAt) {
	}
}
