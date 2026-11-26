package com.novaris.lifesimulator.controller;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisResponse;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisSummary;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalyzeRequest;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ConversationDetail;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ConversationRequest;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ConversationResponse;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ExtractionView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MessageRequest;
import com.novaris.lifesimulator.dto.agent.AgentDtos.OperationView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.TaskView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.TurnResponse;
import com.novaris.lifesimulator.service.agent.AgentTaskService;
import org.springframework.beans.factory.annotation.Value;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportDocument;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ConflictResolution;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.EventView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ManualUpdate;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.service.DecisionHistoryService;
import com.novaris.lifesimulator.service.agent.CapabilityContract;
import com.novaris.lifesimulator.service.agent.CapabilityContractService;
import com.novaris.lifesimulator.service.agent.ConversationService;
import com.novaris.lifesimulator.service.agent.ExtractionService;
import com.novaris.lifesimulator.service.agent.LifeSimulatorAgent;
import com.novaris.lifesimulator.service.agent.OperationService;
import com.novaris.lifesimulator.service.decision.DecisionInputService;
import com.novaris.lifesimulator.service.report.ReportExporter;
import com.novaris.lifesimulator.service.report.ReportService;

/** The LifeSimulatorAgent: capability contract, conversations, confirmation of proposed changes, analysis and reports. */
@RestController
@RequestMapping("/api/v1/agent")
public class AgentController {

	private final LifeSimulatorAgent agent;
	private final ConversationService conversations;
	private final OperationService operations;
	private final CapabilityContractService contract;
	private final DecisionHistoryService history;
	private final ReportService reports;
	private final DecisionInputService decisionInputs;
	private final ExtractionService extraction;

	private final AgentTaskService tasks;
	private final int defaultWaitSeconds;

	public AgentController(LifeSimulatorAgent agent, ConversationService conversations, OperationService operations,
			CapabilityContractService contract, DecisionHistoryService history, ReportService reports,
			DecisionInputService decisionInputs, ExtractionService extraction, AgentTaskService tasks,
			@Value("${lifesimulator.agent.turn-wait-seconds:20}") int defaultWaitSeconds) {
		this.tasks = tasks;
		this.defaultWaitSeconds = Math.max(0, Math.min(60, defaultWaitSeconds));
		this.decisionInputs = decisionInputs;
		this.extraction = extraction;
		this.agent = agent;
		this.conversations = conversations;
		this.operations = operations;
		this.contract = contract;
		this.history = history;
		this.reports = reports;
	}

	@GetMapping("/capabilities")
	CapabilityContract capabilities() {
		return contract.contract();
	}

	@GetMapping("/conversations")
	List<ConversationResponse> conversations() {
		return conversations.list();
	}

	/** Opens a conversation: initialised under the current Master Prompt, with its empty decision record. No model is called. */
	@PostMapping("/conversations")
	@ResponseStatus(HttpStatus.CREATED)
	ConversationResponse createConversation(@Valid @RequestBody(required = false) ConversationRequest request) {
		ConversationResponse created = request == null ? conversations.create(null, null) : conversations.create(request.entityId(), request.title());
		decisionInputs.snapshot(created.id());
		return created;
	}

	@GetMapping("/conversations/{id}")
	ConversationDetail conversation(@PathVariable UUID id) {
		ConversationDetail d = conversations.detail(id);
		return new ConversationDetail(d.conversation(), d.messages(), d.pendingOperations(), tasks.activeTask(id));
	}

	@DeleteMapping("/conversations/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteConversation(@PathVariable UUID id) {
		conversations.delete(id);
	}

	/**
	 * Stores the message and starts the durable task that answers it. Waits up to {@code wait} seconds (default from
	 * configuration, 0 to 60) for a fast answer: 200 with the turn when it is done; 202 with the task id while it is still
	 * running (poll {@code GET /agent/tasks/{taskId}}); the stored error when it failed within the wait. Waiting never
	 * cancels the task.
	 */
	@PostMapping("/conversations/{id}/messages")
	ResponseEntity<TurnResponse> message(@PathVariable UUID id, @Valid @RequestBody MessageRequest request,
			@RequestParam(name = "wait", required = false) Integer wait) {
		TaskView task = tasks.submit(id, request.message(), request.clientRequestId());
		int seconds = wait == null ? defaultWaitSeconds : Math.max(0, Math.min(60, wait));
		TaskView now = seconds == 0 ? task : tasks.await(task.taskId(), Duration.ofSeconds(seconds));
		if ("COMPLETED".equals(now.status()) && now.turn() != null) {
			return ResponseEntity.ok(now.turn());
		}
		if ("FAILED".equals(now.status())) {
			throw tasks.failureOf(now);
		}
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(new TurnResponse(id, now.userMessageId(), null, null, null, null, null, 0, false,
				List.of("The answer is still being prepared. It keeps running on the server; ask for the task to see it when it is ready."),
				now.taskId(), now.status(), null));
	}

	/** The state of the task answering a message; {@code turn} holds the answer once COMPLETED. */
	@GetMapping("/tasks/{taskId}")
	TaskView task(@PathVariable UUID taskId) {
		return tasks.get(taskId);
	}

	/** Starts a FAILED task again (the same stored message, never a duplicate). */
	@PostMapping("/tasks/{taskId}/retry")
	TaskView retryTask(@PathVariable UUID taskId) {
		return tasks.retry(taskId);
	}

	/** The result of retrying extractions: what each one did, and the decision input as it is afterwards. */
	public record RetryResponse(List<ExtractionView> extractions, SnapshotView decisionInput) {
	}

	/** The structured record of the decision discussed in this conversation (created on first use). */
	@GetMapping("/conversations/{id}/decision-input")
	SnapshotView decisionInput(@PathVariable UUID id) {
		return decisionInputs.snapshot(id);
	}

	/** The user's own edits in the decision input table. 409 DECISION_INPUT_STALE when the sheet changed after the version the edit was based on. */
	@PutMapping("/conversations/{id}/decision-input")
	SnapshotView updateDecisionInput(@PathVariable UUID id, @Valid @RequestBody ManualUpdate request) {
		return decisionInputs.update(id, request);
	}

	@PostMapping("/conversations/{id}/decision-input/conflicts/{conflictId}/resolve")
	SnapshotView resolveConflict(@PathVariable UUID id, @PathVariable UUID conflictId, @Valid @RequestBody ConflictResolution request) {
		return decisionInputs.resolveConflict(id, conflictId, request);
	}

	@GetMapping("/conversations/{id}/decision-input/history")
	List<EventView> decisionInputHistory(@PathVariable UUID id) {
		return decisionInputs.history(id);
	}

	/** Retries the extraction of every message that has not been understood yet. */
	@PostMapping("/conversations/{id}/extractions/retry")
	RetryResponse retryExtractions(@PathVariable UUID id) {
		List<ExtractionView> views = extraction.retryUnsynchronised(id).stream().map(ExtractionService.Outcome::view).toList();
		return new RetryResponse(views, decisionInputs.snapshot(id));
	}

	/** Retries the extraction of one message. Safe to repeat: a message that was already understood is not applied again. */
	@PostMapping("/conversations/{id}/messages/{messageId}/extraction/retry")
	RetryResponse retryExtraction(@PathVariable UUID id, @PathVariable UUID messageId) {
		return new RetryResponse(List.of(extraction.retry(id, messageId).view()), decisionInputs.snapshot(id));
	}

	@PostMapping("/operations/{id}/confirm")
	OperationView confirm(@PathVariable UUID id) {
		return operations.confirm(id);
	}

	@PostMapping("/operations/{id}/reject")
	OperationView reject(@PathVariable UUID id) {
		return operations.reject(id);
	}

	@PostMapping("/analyze")
	AnalysisResponse analyze(@Valid @RequestBody AnalyzeRequest request) {
		return agent.analyze(request);
	}

	@GetMapping("/analyses")
	List<AnalysisSummary> analyses(@RequestParam(defaultValue = "20") int limit) {
		return history.recentRuns(limit);
	}

	@GetMapping("/analyses/{id}")
	AnalysisResponse analysis(@PathVariable UUID id) {
		return agent.getAnalysis(id);
	}

	/** {@code format} is json (default), csv or html. The HTML page is print-ready and served with a locked-down policy. */
	@GetMapping("/analyses/{id}/report")
	ResponseEntity<?> report(@PathVariable UUID id, @RequestParam(defaultValue = "json") String format) {
		String f = format.toLowerCase(Locale.ROOT);
		ReportDocument document = reports.forRun(id);
		return switch (f) {
			case "csv" -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
					.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"life-simulator-report.csv\"")
					.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(ReportExporter.csv(document));
			case "html" -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
					.header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
					.contentType(new MediaType("text", "html", StandardCharsets.UTF_8)).body(ReportExporter.html(document));
			default -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(document);
		};
	}
}
