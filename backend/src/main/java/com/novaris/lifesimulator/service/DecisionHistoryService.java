package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisSummary;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.AccuracyResponse;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.AccuracyRow;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecideRequest;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionDetail;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionRequest;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionResponse;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.OutcomeRequest;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.OutcomeResponse;
import com.novaris.lifesimulator.entity.AnalysisRun;
import com.novaris.lifesimulator.entity.DecisionOutcome;
import com.novaris.lifesimulator.entity.DecisionRecord;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AnalysisRunRepository;
import com.novaris.lifesimulator.repository.DecisionOutcomeRepository;
import com.novaris.lifesimulator.repository.DecisionRecordRepository;
import com.novaris.lifesimulator.repository.PlanningEntityRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.agent.AgentJson;

import tools.jackson.databind.JsonNode;

/**
 * Decision history and learning. A decision record has versioned analyses (immutable {@link AnalysisRun}s), the
 * alternative the user chose and the outcomes they later observed. Everything is private to the owning account: every
 * query filters by the authenticated user and a foreign id is a 404.
 *
 * <p>Learning here means arithmetic on the user's own records: the difference between what an analysis planned and what
 * happened. Nothing is pooled across accounts and nothing is guessed.
 */
@Service
public class DecisionHistoryService {

	public static final int MAX_DECISIONS_LISTED = 100;
	private static final Set<String> METRICS = Set.of("MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "MONTHLY_BALANCE", "WEEKLY_TIME_BALANCE",
			"CONFLICT_COUNT", "OBJECTIVE_COST");
	private static final Map<String, String> METRIC_FIELDS = Map.of(
			"MONTHLY_INFLOW", "monthlyInflow", "MONTHLY_OUTFLOW", "monthlyOutflow", "MONTHLY_BALANCE", "monthlyBalance",
			"WEEKLY_TIME_BALANCE", "timeBalance", "CONFLICT_COUNT", "conflictCount", "OBJECTIVE_COST", "activeObjectiveCost");
	private static final String BASELINE_NAME = "Current plan (no change)";

	private final DecisionRecordRepository decisions;
	private final AnalysisRunRepository runs;
	private final DecisionOutcomeRepository outcomes;
	private final PlanningEntityRepository entities;
	private final CurrentUserService currentUser;

	public DecisionHistoryService(DecisionRecordRepository decisions, AnalysisRunRepository runs, DecisionOutcomeRepository outcomes,
			PlanningEntityRepository entities, CurrentUserService currentUser) {
		this.decisions = decisions;
		this.runs = runs;
		this.outcomes = outcomes;
		this.entities = entities;
		this.currentUser = currentUser;
	}

	/* ---------- decisions ---------- */

	@Transactional
	public DecisionResponse create(DecisionRequest request) {
		UUID userId = currentUser.requireUserId();
		requireEntityOwned(request.entityId(), userId);
		DecisionRecord d = new DecisionRecord();
		d.setOwnerUserId(userId);
		d.setEntityId(request.entityId());
		d.setTitle(request.title().trim());
		d.setQuestion(blankToNull(request.question()));
		return toResponse(decisions.saveAndFlush(d), 0, 0);
	}

	@Transactional(readOnly = true)
	public List<DecisionResponse> list() {
		UUID userId = currentUser.requireUserId();
		List<DecisionRecord> page = decisions.findByOwnerUserIdOrderByUpdatedAtDesc(userId, PageRequest.of(0, MAX_DECISIONS_LISTED));
		if (page.isEmpty()) {
			return List.of();
		}
		// Two grouped queries for the whole page instead of two per decision; both stay scoped to the owner and to this page's ids.
		List<UUID> ids = page.stream().map(DecisionRecord::getId).toList();
		Map<UUID, Long> analysisCounts = counts(runs.countByDecision(userId, ids));
		Map<UUID, Long> outcomeCounts = counts(outcomes.countByDecision(userId, ids));
		return page.stream().map(d -> toResponse(d, analysisCounts.getOrDefault(d.getId(), 0L), outcomeCounts.getOrDefault(d.getId(), 0L))).toList();
	}

	private static Map<UUID, Long> counts(List<Object[]> rows) {
		Map<UUID, Long> out = new java.util.HashMap<>();
		for (Object[] row : rows) {
			out.put((UUID) row[0], ((Number) row[1]).longValue());
		}
		return out;
	}

	@Transactional(readOnly = true)
	public DecisionDetail detail(UUID id) {
		UUID userId = currentUser.requireUserId();
		DecisionRecord d = findOwned(id, userId);
		List<AnalysisRun> versions = runs.findByDecisionIdAndOwnerUserIdOrderByVersionAsc(id, userId);
		List<DecisionOutcome> list = outcomes.findByDecisionIdAndOwnerUserIdOrderByRecordedAtAsc(id, userId);
		List<OutcomeResponse> views = list.stream().map(o -> toView(o, d)).toList();
		return new DecisionDetail(toResponse(d, versions.size(), list.size()), versions.stream().map(DecisionHistoryService::toSummary).toList(),
				views, accuracyOf(List.of(d), list));
	}

	@Transactional
	public DecisionResponse decide(UUID id, DecideRequest request) {
		UUID userId = currentUser.requireUserId();
		DecisionRecord d = lockOwned(id, userId);
		if ("ARCHIVED".equals(d.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, "DECISION_ARCHIVED", "An archived decision cannot be changed.");
		}
		d.setChosenAlternative(request.chosenAlternative().trim());
		d.setRationale(blankToNull(request.rationale()));
		d.setStatus("DECIDED");
		d.setDecidedAt(Instant.now());
		return respond(decisions.saveAndFlush(d), userId);
	}

	@Transactional
	public DecisionResponse review(UUID id) {
		UUID userId = currentUser.requireUserId();
		DecisionRecord d = lockOwned(id, userId);
		if (!"DECIDED".equals(d.getStatus()) && !"REVIEWED".equals(d.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, "DECISION_NOT_DECIDED", "Only a decided decision can be marked as reviewed.");
		}
		if (outcomes.findByDecisionIdAndOwnerUserIdOrderByRecordedAtAsc(id, userId).isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "NO_OUTCOMES", "Record at least one outcome before marking the decision as reviewed.");
		}
		d.setStatus("REVIEWED");
		return respond(decisions.saveAndFlush(d), userId);
	}

	@Transactional
	public DecisionResponse archive(UUID id) {
		UUID userId = currentUser.requireUserId();
		DecisionRecord d = lockOwned(id, userId);
		d.setStatus("ARCHIVED");
		return respond(decisions.saveAndFlush(d), userId);
	}

	@Transactional
	public void delete(UUID id) {
		UUID userId = currentUser.requireUserId();
		decisions.delete(findOwned(id, userId));
	}

	/* ---------- outcomes ---------- */

	@Transactional
	public OutcomeResponse recordOutcome(UUID decisionId, OutcomeRequest request) {
		UUID userId = currentUser.requireUserId();
		DecisionRecord d = lockOwned(decisionId, userId);
		if (!"DECIDED".equals(d.getStatus()) && !"REVIEWED".equals(d.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, "DECISION_NOT_DECIDED", "Outcomes can only be recorded after the decision was made.");
		}
		String metric = request.metric().trim().toUpperCase(Locale.ROOT);
		if (!METRICS.contains(metric)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_METRIC", "Metric must be one of " + new java.util.TreeSet<>(METRICS) + ".");
		}
		BigDecimal planned = request.planned() == null ? plannedFromAnalysis(d, metric) : request.planned();
		DecisionOutcome o = new DecisionOutcome();
		o.setDecisionId(decisionId);
		o.setOwnerUserId(userId);
		o.setMetric(metric);
		o.setPlanned(planned == null ? null : PlanningCalculator.scale2(planned));
		o.setActual(PlanningCalculator.scale2(request.actual()));
		o.setNote(blankToNull(request.note()));
		o.setRecordedAt(Instant.now());
		return toView(outcomes.saveAndFlush(o), d);
	}

	@Transactional(readOnly = true)
	public AccuracyResponse accuracy() {
		UUID userId = currentUser.requireUserId();
		List<DecisionOutcome> all = outcomes.findByOwnerUserId(userId);
		return accuracyOf(List.of(), all);
	}

	/* ---------- analysis runs ---------- */

	/** Stores an analysis. With a decision it becomes the next version of that decision; without one it is a free-standing run. */
	@Transactional
	public AnalysisRun saveRun(AnalysisRun run, UUID decisionId) {
		UUID userId = currentUser.requireUserId();
		run.setOwnerUserId(userId);
		if (decisionId != null) {
			lockOwned(decisionId, userId);
			run.setDecisionId(decisionId);
			run.setVersion(runs.maxVersion(decisionId) + 1);
		}
		else {
			run.setVersion(1);
		}
		return runs.saveAndFlush(run);
	}

	/** The analysis already made for this Analyze now click (same client request id), if any. */
	@Transactional(readOnly = true)
	public java.util.Optional<UUID> runIdForClientRequest(UUID clientRequestId) {
		if (clientRequestId == null) {
			return java.util.Optional.empty();
		}
		return runs.findByOwnerUserIdAndClientRequestId(currentUser.requireUserId(), clientRequestId).map(AnalysisRun::getId);
	}

	@Transactional(readOnly = true)
	public AnalysisRun getRun(UUID id) {
		UUID userId = currentUser.requireUserId();
		return runs.findByIdAndOwnerUserId(id, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ANALYSIS_NOT_FOUND", "Analysis not found."));
	}

	@Transactional(readOnly = true)
	public List<AnalysisSummary> recentRuns(int limit) {
		UUID userId = currentUser.requireUserId();
		return runs.findByOwnerUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, Math.max(1, Math.min(50, limit)))).stream()
				.map(DecisionHistoryService::toSummary).toList();
	}

	/** Compact history for the Agent and for reports: what the user decided and analysed recently. */
	@Transactional(readOnly = true)
	public Map<String, Object> historySnapshot(int limit) {
		UUID userId = currentUser.requireUserId();
		int n = Math.max(1, Math.min(10, limit));
		List<Map<String, Object>> decisionRows = new ArrayList<>();
		for (DecisionRecord d : decisions.findByOwnerUserIdOrderByUpdatedAtDesc(userId, PageRequest.of(0, n))) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("title", d.getTitle());
			row.put("status", d.getStatus());
			row.put("chosenAlternative", d.getChosenAlternative());
			row.put("decidedAt", d.getDecidedAt() == null ? null : d.getDecidedAt().toString());
			row.put("analyses", runs.findByDecisionIdAndOwnerUserIdOrderByVersionAsc(d.getId(), userId).size());
			row.put("outcomes", outcomes.findByDecisionIdAndOwnerUserIdOrderByRecordedAtAsc(d.getId(), userId).size());
			decisionRows.add(row);
		}
		List<Map<String, Object>> runRows = new ArrayList<>();
		for (AnalysisRun r : runs.findByOwnerUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, n))) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("objective", r.getObjective());
			row.put("capability", r.getCapability());
			row.put("planSource", r.getPlanSource());
			row.put("engineVersion", r.getEngineVersion());
			row.put("createdAt", r.getCreatedAt().toString());
			runRows.add(row);
		}
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("decisions", decisionRows);
		out.put("analyses", runRows);
		out.put("accuracy", accuracyOf(List.of(), outcomes.findByOwnerUserId(userId)));
		return out;
	}

	/* ---------- planned values and accuracy ---------- */

	/**
	 * The planned value of {@code metric} for the alternative the user chose, read from the newest stored analysis that
	 * simulated it. Returns null when there is none; nothing is estimated.
	 */
	private BigDecimal plannedFromAnalysis(DecisionRecord d, String metric) {
		if (d.getChosenAlternative() == null) {
			return null;
		}
		List<AnalysisRun> versions = runs.findByDecisionIdAndOwnerUserIdOrderByVersionAsc(d.getId(), d.getOwnerUserId());
		for (int i = versions.size() - 1; i >= 0; i--) {
			try {
				JsonNode response = AgentJson.MAPPER.readTree(versions.get(i).getResultsJson());
				for (JsonNode step : response.path("steps")) {
					if (!"run_simulation".equals(step.path("tool").asString(""))) {
						continue;
					}
					JsonNode data = step.path("data");
					JsonNode metrics = null;
					if (BASELINE_NAME.equalsIgnoreCase(d.getChosenAlternative())) {
						metrics = data.path("baseline");
					}
					for (JsonNode s : data.path("scenarios")) {
						if (s.path("name").asString("").equalsIgnoreCase(d.getChosenAlternative())) {
							metrics = s.path("metrics");
						}
					}
					if (metrics != null && metrics.has(METRIC_FIELDS.get(metric))) {
						// The newest analysis that simulated it is the plan. If it could not calculate this figure the plan has none: an older
						// analysis must not stand in for it, and unknown is not 0.
						JsonNode planned = metrics.path(METRIC_FIELDS.get(metric));
						return planned.isNumber() ? planned.decimalValue() : null;
					}
				}
			}
			catch (RuntimeException ignored) {
				// an unreadable stored result simply provides no plan
			}
		}
		return null;
	}

	static AccuracyResponse accuracyOf(List<DecisionRecord> ignored, List<DecisionOutcome> all) {
		Map<String, List<BigDecimal>> errorsByMetric = new LinkedHashMap<>();
		Set<UUID> decisionsWithOutcomes = new java.util.HashSet<>();
		int comparable = 0;
		for (DecisionOutcome o : all) {
			decisionsWithOutcomes.add(o.getDecisionId());
			if (o.getPlanned() != null) {
				comparable++;
				errorsByMetric.computeIfAbsent(o.getMetric(), k -> new ArrayList<>()).add(o.getActual().subtract(o.getPlanned()));
			}
		}
		List<AccuracyRow> rows = new ArrayList<>();
		errorsByMetric.forEach((metric, errors) -> {
			BigDecimal n = BigDecimal.valueOf(errors.size());
			BigDecimal abs = errors.stream().map(BigDecimal::abs).reduce(BigDecimal.ZERO, BigDecimal::add);
			BigDecimal sum = errors.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
			rows.add(new AccuracyRow(metric, errors.size(), abs.divide(n, 2, RoundingMode.HALF_UP), sum.divide(n, 2, RoundingMode.HALF_UP)));
		});
		List<String> notes = new ArrayList<>();
		notes.add("Error = actual minus planned. Bias is the average error: positive means reality ended above the plan.");
		if (comparable == 0) {
			notes.add("No outcome has a planned value yet, so there is nothing to compare.");
		}
		return new AccuracyResponse(decisionsWithOutcomes.size(), comparable, rows, notes);
	}

	/* ---------- lookups and mapping ---------- */

	private DecisionRecord findOwned(UUID id, UUID userId) {
		return decisions.findByIdAndOwnerUserId(id, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DECISION_NOT_FOUND", "Decision not found."));
	}

	private DecisionRecord lockOwned(UUID id, UUID userId) {
		return decisions.findByIdAndOwnerUserIdForUpdate(id, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DECISION_NOT_FOUND", "Decision not found."));
	}

	private void requireEntityOwned(UUID entityId, UUID userId) {
		if (entityId != null && entities.findByIdAndOwnerUserId(entityId, userId).isEmpty()) {
			throw new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found.");
		}
	}

	private DecisionResponse respond(DecisionRecord d, UUID userId) {
		return toResponse(d, runs.findByDecisionIdAndOwnerUserIdOrderByVersionAsc(d.getId(), userId).size(),
				outcomes.findByDecisionIdAndOwnerUserIdOrderByRecordedAtAsc(d.getId(), userId).size());
	}

	private static DecisionResponse toResponse(DecisionRecord d, long analyses, long outcomeCount) {
		return new DecisionResponse(d.getId(), d.getEntityId(), d.getTitle(), d.getQuestion(), d.getStatus(), d.getChosenAlternative(),
				d.getRationale(), d.getDecidedAt(), d.getCreatedAt(), d.getUpdatedAt(), analyses, outcomeCount);
	}

	private OutcomeResponse toView(DecisionOutcome o, DecisionRecord d) {
		BigDecimal error = o.getPlanned() == null ? null : PlanningCalculator.scale2(o.getActual().subtract(o.getPlanned()));
		return new OutcomeResponse(o.getId(), o.getMetric(), o.getPlanned(), o.getActual(), error, o.getNote(), o.getRecordedAt(),
				o.getPlanned() == null ? null : "Recorded plan");
	}

	static AnalysisSummary toSummary(AnalysisRun r) {
		return new AnalysisSummary(r.getId(), r.getDecisionId(), r.getDecisionId() == null ? null : r.getVersion(), r.getEntityId(),
				r.getObjective(), r.getCapability(), r.getPlanSource(), r.getProviderLabel(), r.getEngineVersion(), r.getCreatedAt());
	}

	private static String blankToNull(String v) {
		return v == null || v.isBlank() ? null : v.trim();
	}
}
