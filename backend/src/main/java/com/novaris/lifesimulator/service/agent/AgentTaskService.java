package com.novaris.lifesimulator.service.agent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.novaris.lifesimulator.dto.agent.AgentDtos.TaskView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.TurnResponse;
import com.novaris.lifesimulator.entity.AgentMessage;
import com.novaris.lifesimulator.entity.AgentTask;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AgentTaskRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

/**
 * The lifecycle of the AI tasks that answer user messages.
 *
 * <ol>
 * <li><b>Submit</b>: the message and its PENDING task are stored in one transaction; the task is handed to the background
 * executor after the commit. A repeated submission with the same client request id returns the same task (no second
 * message). While a conversation has an unfinished task, a new message is refused (answers stay in order).</li>
 * <li><b>Process</b> ({@link AgentTurnProcessor}): claimed under a row lock with a lease, answered, applied exactly once.</li>
 * <li><b>Wait</b>: the HTTP request may wait a few seconds for a fast answer; otherwise it returns the task and the
 * browser polls. The browser giving up (or closing) never cancels the task.</li>
 * <li><b>Recover</b>: every few seconds PENDING tasks and tasks whose lease ran out are started again; at start-up, tasks
 * that were PROCESSING in a previous run of the server are started again. A task is started at most
 * {@code max-task-attempts} times; then it is FAILED and can be retried by the user.</li>
 * </ol>
 */
@Service
public class AgentTaskService {

	private static final Logger log = LoggerFactory.getLogger(AgentTaskService.class);
	private static final Set<String> RETRYABLE_CODES = Set.of("AI_TIMEOUT", "AI_UNREACHABLE", "AI_PROVIDER_ERROR", "AI_RATE_LIMITED", "AI_PLATFORM_BUSY", "AGENT_EMPTY_REPLY",
			"AI_USAGE_LIMIT", "AI_BAD_RESPONSE", "AI_MODEL_UNAVAILABLE", "AGENT_INVALID_OUTPUT", "AGENT_TASK_ERROR", "AGENT_TASK_ABANDONED", "AI_QUOTA_EXCEEDED");

	private final AgentTaskRepository tasks;
	private final ConversationService conversations;
	private final ExtractionService extraction;
	private final MasterPromptManager prompts;
	private final AgentTurnProcessor processor;
	private final TaskExecutor executor;
	private final CurrentUserService currentUser;
	private final Clock clock;
	private final TransactionTemplate tx;
	private final int maxAttempts;
	private final Instant bootTime;

	public AgentTaskService(AgentTaskRepository tasks, ConversationService conversations, ExtractionService extraction, MasterPromptManager prompts,
			AgentTurnProcessor processor, @Qualifier("agentTaskExecutor") TaskExecutor executor, CurrentUserService currentUser, Clock clock,
			PlatformTransactionManager tm, @Value("${lifesimulator.agent.max-task-attempts:3}") int maxAttempts) {
		this.tasks = tasks;
		this.conversations = conversations;
		this.extraction = extraction;
		this.prompts = prompts;
		this.processor = processor;
		this.executor = executor;
		this.currentUser = currentUser;
		this.clock = clock;
		this.tx = new TransactionTemplate(tm);
		this.maxAttempts = Math.max(1, maxAttempts);
		this.bootTime = Instant.now(clock);
	}

	/* ================================ submit ================================ */

	public TaskView submit(UUID conversationId, String message, UUID clientRequestId) {
		UUID userId = currentUser.requireUserId();
		conversations.requireOwned(conversationId);
		if (clientRequestId != null) {
			var existing = tasks.findByConversationIdAndClientRequestIdAndOwnerUserId(conversationId, clientRequestId, userId);
			if (existing.isPresent()) {
				return view(existing.get());
			}
		}
		List<AgentTask> open = tasks.findByConversationIdAndOwnerUserIdAndStatusInOrderByCreatedAtAsc(conversationId, userId,
				List.of(AgentTask.PENDING, AgentTask.PROCESSING));
		if (!open.isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "AGENT_TASK_IN_PROGRESS",
					"Your previous message is still being answered. Wait for that answer (it keeps running even if you leave the page), then send the next one.");
		}
		String text = message.trim();
		AgentTask created;
		try {
			created = tx.execute(status -> {
				AgentMessage user = conversations.append(conversationId, "USER", text, null);
				extraction.begin(conversationId, user.getId());
				AgentTask t = new AgentTask();
				t.setOwnerUserId(userId);
				t.setConversationId(conversationId);
				t.setUserMessageId(user.getId());
				t.setClientRequestId(clientRequestId);
				t.setPromptVersion(prompts.version());
				AgentTask saved = tasks.saveAndFlush(t);
				TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
					@Override
					public void afterCommit() {
						dispatch(saved.getId());
					}
				});
				return saved;
			});
		}
		catch (DataIntegrityViolationException race) {
			// The same client request arrived twice at the same moment: the first one won, return it.
			if (clientRequestId != null) {
				return tasks.findByConversationIdAndClientRequestIdAndOwnerUserId(conversationId, clientRequestId, userId).map(this::view).orElseThrow(() -> race);
			}
			throw race;
		}
		return view(created);
	}

	/** Hands a task to the background executor. A full queue leaves it PENDING for the recovery sweep. */
	void dispatch(UUID taskId) {
		try {
			executor.execute(() -> processor.process(taskId));
		}
		catch (RejectedExecutionException e) {
			log.warn("agent_task_queue_full task={}", taskId);
		}
	}

	/* ================================= read ================================= */

	public TaskView get(UUID taskId) {
		UUID userId = currentUser.requireUserId();
		return view(tasks.findByIdAndOwnerUserId(taskId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AGENT_TASK_NOT_FOUND", "Task not found.")));
	}

	/**
	 * Waits up to {@code wait} for the task to finish, polling the database (the worker runs elsewhere). Returns the task
	 * as it is then; it never cancels anything.
	 */
	public TaskView await(UUID taskId, Duration wait) {
		UUID userId = currentUser.requireUserId();
		long deadline = System.nanoTime() + wait.toNanos();
		long pause = 50;
		while (true) {
			AgentTask t = tasks.findByIdAndOwnerUserId(taskId, userId)
					.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AGENT_TASK_NOT_FOUND", "Task not found."));
			if (isFinished(t) || System.nanoTime() >= deadline) {
				return view(t);
			}
			try {
				Thread.sleep(pause);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return view(t);
			}
			pause = Math.min(500, pause * 2);
		}
	}

	/** The unfinished task of a conversation, or the latest one if it FAILED (so the page can offer Retry); null otherwise. */
	public TaskView activeTask(UUID conversationId) {
		UUID userId = currentUser.requireUserId();
		List<AgentTask> latest = tasks.findByConversationIdAndOwnerUserIdOrderByCreatedAtDesc(conversationId, userId, PageRequest.of(0, 1));
		if (latest.isEmpty()) {
			return null;
		}
		AgentTask t = latest.get(0);
		return AgentTask.COMPLETED.equals(t.getStatus()) ? null : view(t);
	}

	/* ================================ retry ================================= */

	/** Starts a FAILED task again (the same message, no duplicate). A finished task is returned as it is. */
	public TaskView retry(UUID taskId) {
		UUID userId = currentUser.requireUserId();
		AgentTask t = tasks.findByIdAndOwnerUserId(taskId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "AGENT_TASK_NOT_FOUND", "Task not found."));
		if (AgentTask.FAILED.equals(t.getStatus())) {
			tx.executeWithoutResult(status -> {
				AgentTask locked = tasks.findByIdForUpdate(taskId).orElseThrow();
				if (AgentTask.FAILED.equals(locked.getStatus())) {
					locked.setStatus(AgentTask.PENDING);
					locked.setAttempts(0);
					locked.setErrorCode(null);
					locked.setErrorMessage(null);
					locked.setErrorStatus(null);
					locked.setCompletedAt(null);
					tasks.saveAndFlush(locked);
					TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
						@Override
						public void afterCommit() {
							dispatch(taskId);
						}
					});
				}
			});
		}
		else if (!AgentTask.COMPLETED.equals(t.getStatus())) {
			dispatch(taskId); // a claimed task whose worker is alive is not taken over (the claim checks the lease)
		}
		return get(taskId);
	}

	/* =============================== recovery =============================== */

	/** At start-up, tasks left PROCESSING by an earlier run of this server have no worker any more: they are restarted. */
	@EventListener(ApplicationReadyEvent.class)
	public void recoverAfterRestart() {
		int reset = tx.execute(status -> {
			int n = 0;
			for (UUID id : tasks.findRecoverable(Instant.now(clock).plus(Duration.ofDays(3650)), PageRequest.of(0, 500))) {
				AgentTask t = tasks.findByIdForUpdate(id).orElse(null);
				if (t != null && AgentTask.PROCESSING.equals(t.getStatus()) && t.getStartedAt() != null && t.getStartedAt().isBefore(bootTime)) {
					t.setStatus(AgentTask.PENDING);
					t.setLeaseUntil(null);
					tasks.saveAndFlush(t);
					n++;
				}
			}
			return n;
		});
		if (reset > 0) {
			log.info("agent_tasks_recovered_after_restart count={}", reset);
		}
		sweep();
	}

	/** Starts PENDING tasks and tasks whose worker's lease has run out; gives up on a task after the maximum attempts. */
	@Scheduled(fixedDelayString = "${lifesimulator.agent.recovery-interval-millis:15000}", initialDelayString = "${lifesimulator.agent.recovery-interval-millis:15000}")
	public void sweep() {
		List<UUID> ids;
		try {
			ids = tasks.findRecoverable(Instant.now(clock), PageRequest.of(0, 50));
		}
		catch (RuntimeException e) {
			log.debug("agent_task_sweep_skipped error={}", e.getClass().getSimpleName());
			return;
		}
		for (UUID id : ids) {
			Boolean exhausted = tx.execute(status -> {
				AgentTask t = tasks.findByIdForUpdate(id).orElse(null);
				if (t == null || t.getAttempts() < maxAttempts) {
					return false;
				}
				if (AgentTask.PROCESSING.equals(t.getStatus()) || AgentTask.PENDING.equals(t.getStatus())) {
					t.setStatus(AgentTask.FAILED);
					t.setErrorStatus(503);
					t.setErrorCode("AGENT_TASK_ABANDONED");
					t.setErrorMessage("The answer was started " + t.getAttempts() + " times without finishing. What you wrote is kept; you can retry.");
					t.setLeaseUntil(null);
					t.setCompletedAt(Instant.now(clock));
					tasks.saveAndFlush(t);
				}
				return true;
			});
			if (!Boolean.TRUE.equals(exhausted)) {
				dispatch(id);
			}
		}
	}

	/* ================================ views ================================= */

	static boolean isFinished(AgentTask t) {
		return AgentTask.COMPLETED.equals(t.getStatus()) || AgentTask.FAILED.equals(t.getStatus());
	}

	TaskView view(AgentTask t) {
		TurnResponse turn = null;
		if (AgentTask.COMPLETED.equals(t.getStatus()) && t.getResponseJson() != null) {
			try {
				turn = AgentJson.MAPPER.treeToValue(AgentJson.MAPPER.readTree(t.getResponseJson()).path("turn"), TurnResponse.class);
			}
			catch (RuntimeException e) {
				log.warn("agent_task_view_unreadable task={}", t.getId());
			}
		}
		boolean retryable = AgentTask.FAILED.equals(t.getStatus()) && (t.getErrorCode() == null || RETRYABLE_CODES.contains(t.getErrorCode()));
		return new TaskView(t.getId(), t.getConversationId(), t.getUserMessageId(), t.getStatus(), t.getAttempts(), t.getErrorCode(), t.getErrorMessage(),
				retryable, t.getCreatedAt(), t.getStartedAt(), t.getCompletedAt(), turn);
	}

	/** The API error a FAILED task stands for, with the HTTP status stored with it (what a synchronous request would have answered). */
	public ApiException failureOf(TaskView t) {
		HttpStatus status = tasks.findById(t.taskId()).map(AgentTask::getErrorStatus).map(HttpStatus::resolve).orElse(null);
		return new ApiException(status == null ? HttpStatus.BAD_GATEWAY : status, t.errorCode() == null ? "AGENT_TASK_ERROR" : t.errorCode(),
				t.errorMessage() == null ? "The answer could not be completed." : t.errorMessage());
	}
}
