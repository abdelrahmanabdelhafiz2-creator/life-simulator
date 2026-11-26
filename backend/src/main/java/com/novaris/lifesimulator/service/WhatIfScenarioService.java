package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.Deltas;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.Metrics;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.ScenarioIssue;
import com.novaris.lifesimulator.entity.ScenarioModification;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.WhatIfScenario;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.ScenarioModificationRepository;
import com.novaris.lifesimulator.repository.WhatIfScenarioRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.PlanningCalculator.Inputs;
import com.novaris.lifesimulator.service.PlanningCalculator.Snapshot;

/**
 * Scenario CRUD plus deterministic evaluation. Evaluation reads the user's plan once (one {@link Snapshot}),
 * then computes the baseline and the scenario from that same snapshot using {@link PlanningCalculator} and the
 * rules in {@link ConflictDetectionService}. It never writes to goals, schedule, income or expenses.
 */
@Service
public class WhatIfScenarioService {

	public static final String AVAILABLE_WEEKLY_HOURS = "AVAILABLE_WEEKLY_HOURS";
	public static final String REQUIRED_GOAL_HOURS = "REQUIRED_GOAL_HOURS";
	public static final String MONTHLY_INCOME = "MONTHLY_INCOME";
	public static final String MONTHLY_EXPENSES = "MONTHLY_EXPENSES";
	public static final String SAVINGS_TARGET = "SAVINGS_TARGET";

	public static final String ISSUE_AVAILABLE_EXCEEDS_CAPACITY = "SCENARIO_AVAILABLE_EXCEEDS_CAPACITY";
	public static final String ISSUE_REQUIRED_BELOW_HIGH_PRIORITY = "SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY";

	private static final Set<String> ALLOWED_FIELDS = Set.of(
			AVAILABLE_WEEKLY_HOURS,
			REQUIRED_GOAL_HOURS,
			MONTHLY_INCOME,
			MONTHLY_EXPENSES,
			SAVINGS_TARGET);

	private final WhatIfScenarioRepository scenarioRepository;
	private final ScenarioModificationRepository modificationRepository;
	private final ConflictDetectionService conflictDetectionService;
	private final CurrentUserService currentUser;

	public WhatIfScenarioService(WhatIfScenarioRepository scenarioRepository,
			ScenarioModificationRepository modificationRepository,
			ConflictDetectionService conflictDetectionService,
			CurrentUserService currentUser) {
		this.scenarioRepository = scenarioRepository;
		this.modificationRepository = modificationRepository;
		this.conflictDetectionService = conflictDetectionService;
		this.currentUser = currentUser;
	}

	/** Creates a scenario with no stored values. */
	@Transactional
	public WhatIfScenario create(String name) {
		return create(name, null);
	}

	/**
	 * Creates a scenario and its values in one transaction. Every value is validated before anything is written, and
	 * a duplicate name is reported as {@code 409 SCENARIO_NAME_TAKEN}; in either case nothing is persisted.
	 *
	 * @param modifications field to value; {@code null} means no values
	 */
	@Transactional
	public WhatIfScenario create(String name, Map<String, BigDecimal> modifications) {
		Map<String, BigDecimal> validated = validateModifications(modifications);
		String trimmed = name.trim();
		User owner = currentUser.requireUser();
		requireNameAvailable(owner.getId(), trimmed, null);

		WhatIfScenario scenario = new WhatIfScenario();
		scenario.setOwner(owner);
		scenario.setName(trimmed);
		WhatIfScenario saved = saveAndFlush(scenario);
		replaceModifications(saved, List.of(), validated);
		modificationRepository.flush();
		return saved;
	}

	@Transactional(readOnly = true)
	public List<WhatIfScenario> listByOwner() {
		return scenarioRepository.findByOwner_IdOrderByUpdatedAtDesc(currentUser.requireUserId());
	}

	@Transactional(readOnly = true)
	public WhatIfScenario get(UUID id) {
		return findOwned(id);
	}

	/** Renames a scenario and leaves its stored values untouched. */
	@Transactional
	public WhatIfScenario update(UUID id, String name) {
		return update(id, name, null);
	}

	/**
	 * Renames a scenario and, when {@code modifications} is not null, replaces its stored values with exactly that
	 * set (missing fields are removed). Name and values change in one transaction under a row lock, so concurrent
	 * edits are serialized and a rejected value leaves the previous state untouched.
	 */
	@Transactional
	public WhatIfScenario update(UUID id, String name, Map<String, BigDecimal> modifications) {
		Map<String, BigDecimal> validated = modifications == null ? null : validateModifications(modifications);
		WhatIfScenario scenario = findOwnedForUpdate(id);
		boolean changed = false;

		String trimmed = name.trim();
		if (!trimmed.equals(scenario.getName())) {
			requireNameAvailable(scenario.getOwner().getId(), trimmed, id);
			scenario.setName(trimmed);
			changed = true;
		}
		List<ScenarioModification> current = modificationRepository.findByScenario_Id(id);
		if (validated != null) {
			changed |= replaceModifications(scenario, current, validated);
		}
		else {
			scenario.setModifications(new ArrayList<>(current));
		}
		if (changed) {
			scenario.touch();
		}
		WhatIfScenario saved = saveAndFlush(scenario);
		modificationRepository.flush();
		return saved;
	}

	/**
	 * Deletes a scenario and, through {@code ON DELETE CASCADE}, its stored values.
	 *
	 * <p>The scenario is loaded without its modifications on purpose. Loading them and then deleting the parent made
	 * Hibernate fail at flush with a {@code TransientPropertyValueException} (children that still reference a removed
	 * parent), which surfaced as {@code 500} for every scenario that had at least one value.
	 */
	@Transactional
	public void delete(UUID id) {
		scenarioRepository.delete(findOwnedForUpdate(id));
	}

	/** Sets one value (insert or update). The scenario row is locked so two first-time writers cannot collide. */
	@Transactional
	public ScenarioModification addModification(UUID scenarioId, String fieldName, BigDecimal newValue) {
		BigDecimal value = validateModification(fieldName, newValue);
		WhatIfScenario scenario = findOwnedForUpdate(scenarioId);
		ScenarioModification existing = modificationRepository.findByScenario_IdAndFieldName(scenarioId, fieldName);
		scenario.touch();
		if (existing != null) {
			existing.setNumericValue(value);
			return modificationRepository.save(existing);
		}
		ScenarioModification modification = new ScenarioModification();
		modification.setScenario(scenario);
		modification.setFieldName(fieldName);
		modification.setNumericValue(value);
		return modificationRepository.save(modification);
	}

	@Transactional
	public void deleteModification(UUID scenarioId, String fieldName) {
		WhatIfScenario scenario = findOwnedForUpdate(scenarioId);
		ScenarioModification existing = modificationRepository.findByScenario_IdAndFieldName(scenarioId, fieldName);
		if (existing != null) {
			modificationRepository.delete(existing);
			scenario.touch();
		}
	}

	@Transactional(readOnly = true)
	public List<ScenarioModification> getModifications(UUID scenarioId) {
		findOwned(scenarioId);
		return modificationRepository.findByScenario_Id(scenarioId);
	}

	/**
	 * Deterministic evaluation of a saved scenario against the user's persisted plan.
	 * Marked readOnly = true so it is guaranteed never to mutate goals, schedule, income, or expenses.
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public ScenarioEvaluationResponse evaluate(UUID scenarioId) {
		WhatIfScenario scenario = findOwned(scenarioId);
		Map<String, BigDecimal> mods = modificationRepository.findByScenario_Id(scenarioId).stream()
				.collect(Collectors.toMap(ScenarioModification::getFieldName,
						ScenarioModification::getNumericValue, (a, b) -> b));
		return evaluateWithModifications(scenario.getId(), scenario.getName(), mods);
	}

	/**
	 * Evaluates unsaved values for the authenticated user. Values are validated (unknown field, negative, over
	 * a hard bound) and rejected with HTTP 400; logically contradictory but valid values are accepted and
	 * reported as issues. An empty map evaluates the baseline only.
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public ScenarioEvaluationResponse evaluateAdHoc(Map<String, BigDecimal> modifications, LocalDate analysisDate) {
		currentUser.requireUserId();
		Map<String, BigDecimal> validated = validateModifications(modifications);
		return evaluateSnapshot(null, null, validated, analysisDate == null ? LocalDate.now() : analysisDate);
	}

	/**
	 * Evaluates stored modification values (already validated when they were saved). The authenticated user
	 * is always taken from the security context.
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public ScenarioEvaluationResponse evaluateWithModifications(UUID scenarioId, String name, Map<String, BigDecimal> mods) {
		Map<String, BigDecimal> normalized = new LinkedHashMap<>();
		if (mods != null) {
			mods.forEach((field, value) -> {
				if (ALLOWED_FIELDS.contains(field) && value != null) {
					normalized.put(field, PlanningCalculator.scale2(value));
				}
			});
		}
		return evaluateSnapshot(scenarioId, name, normalized, LocalDate.now());
	}

	private ScenarioEvaluationResponse evaluateSnapshot(UUID scenarioId, String name,
			Map<String, BigDecimal> mods, LocalDate analysisDate) {
		Snapshot snapshot = conflictDetectionService.loadSnapshot();
		Inputs base = snapshot.baselineInputs();
		Inputs scenario = base.withOverrides(
				mods.get(AVAILABLE_WEEKLY_HOURS), mods.get(REQUIRED_GOAL_HOURS), mods.get(MONTHLY_INCOME),
				mods.get(MONTHLY_EXPENSES), mods.get(SAVINGS_TARGET));

		List<ConflictResponse> baselineConflicts = conflictDetectionService.detect(snapshot, base, analysisDate);
		List<ConflictResponse> scenarioConflicts = scenario.equals(base)
				? baselineConflicts
				: conflictDetectionService.detect(snapshot, scenario, analysisDate);

		Set<String> baseIds = baselineConflicts.stream().map(ConflictResponse::id).collect(Collectors.toSet());
		Set<String> scnIds = scenarioConflicts.stream().map(ConflictResponse::id).collect(Collectors.toSet());
		List<ConflictResponse> resolved = baselineConflicts.stream().filter(c -> !scnIds.contains(c.id())).toList();
		List<ConflictResponse> added = scenarioConflicts.stream().filter(c -> !baseIds.contains(c.id())).toList();

		BigDecimal committed = snapshot.committedWeeklyHours();
		BigDecimal highRequired = snapshot.highPriorityRequiredHours();
		BigDecimal activeGoalBudget = snapshot.activeGoalBudget();
		Metrics baseMetrics = metrics(snapshot, committed, highRequired, activeGoalBudget, base, baselineConflicts.size());
		Metrics scnMetrics = metrics(snapshot, committed, highRequired, activeGoalBudget, scenario, scenarioConflicts.size());
		Deltas deltas = new Deltas(
				diff(scnMetrics.availableWeeklyHours(), baseMetrics.availableWeeklyHours()),
				diff(scnMetrics.requiredGoalHours(), baseMetrics.requiredGoalHours()),
				diff(scnMetrics.weeklyTimeBalance(), baseMetrics.weeklyTimeBalance()),
				diff(scnMetrics.monthlyIncome(), baseMetrics.monthlyIncome()),
				diff(scnMetrics.monthlyExpenses(), baseMetrics.monthlyExpenses()),
				diff(scnMetrics.monthlyBalance(), baseMetrics.monthlyBalance()),
				diff(scnMetrics.savingsGap(), baseMetrics.savingsGap()),
				scnMetrics.conflictCount() - baseMetrics.conflictCount());

		return new ScenarioEvaluationResponse(
				scenarioId, name, analysisDate, baseMetrics, scnMetrics, deltas,
				baselineConflicts, scenarioConflicts, resolved, added,
				buildIssues(snapshot, scenario, highRequired));
	}

	private Metrics metrics(Snapshot snapshot, BigDecimal committed, BigDecimal highRequired,
			BigDecimal activeGoalBudget, Inputs inputs, int conflictCount) {
		return new Metrics(
				snapshot.weeklyCapacityHours(), committed, inputs.availableWeeklyHours(), inputs.requiredGoalHours(),
				inputs.weeklyTimeBalance(), highRequired, inputs.monthlyIncome(), inputs.monthlyExpenses(),
				inputs.monthlyBalance(), inputs.savingsTarget(), inputs.savingsGap(), activeGoalBudget, conflictCount);
	}

	/**
	 * Contradiction warnings. Both invariants hold for the stored plan (available never exceeds capacity;
	 * high-priority hours are a subset of required hours), so they can only fire for overridden values.
	 */
	private List<ScenarioIssue> buildIssues(Snapshot snapshot, Inputs scenario, BigDecimal highRequired) {
		List<ScenarioIssue> issues = new ArrayList<>();
		if (scenario.availableWeeklyHours().compareTo(snapshot.weeklyCapacityHours()) > 0) {
			issues.add(new ScenarioIssue(ISSUE_AVAILABLE_EXCEEDS_CAPACITY, "WARNING", List.of(AVAILABLE_WEEKLY_HOURS),
					"Available hours (" + PlanningCalculator.formatHours(scenario.availableWeeklyHours())
							+ ") are higher than your weekly capacity ("
							+ PlanningCalculator.formatHours(snapshot.weeklyCapacityHours())
							+ "). Change weekly capacity in Settings, or lower this value."));
		}
		if (scenario.requiredGoalHours().compareTo(highRequired) < 0) {
			int count = snapshot.activeHighPriorityGoalCount();
			issues.add(new ScenarioIssue(ISSUE_REQUIRED_BELOW_HIGH_PRIORITY, "WARNING", List.of(REQUIRED_GOAL_HOURS),
					"Required goal hours (" + PlanningCalculator.formatHours(scenario.requiredGoalHours())
							+ ") are lower than the " + PlanningCalculator.formatHours(highRequired)
							+ " hours needed by your " + count + " active High-priority goal" + (count == 1 ? "" : "s")
							+ ". Edit those goals in Life Map to model this change; time results may not be meaningful."));
		}
		return issues;
	}

	/** Validates every entry and returns the values rounded half-up to two decimals. */
	Map<String, BigDecimal> validateModifications(Map<String, BigDecimal> modifications) {
		Map<String, BigDecimal> validated = new LinkedHashMap<>();
		if (modifications == null) {
			return validated;
		}
		modifications.forEach((field, value) -> validated.put(field, validateModification(field, value)));
		return validated;
	}

	private BigDecimal validateModification(String fieldName, BigDecimal value) {
		if (fieldName == null || !ALLOWED_FIELDS.contains(fieldName)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCENARIO_FIELD",
					"Field must be AVAILABLE_WEEKLY_HOURS, REQUIRED_GOAL_HOURS, MONTHLY_INCOME, MONTHLY_EXPENSES, or SAVINGS_TARGET.");
		}
		if (value == null) {
			throw invalidValue(fieldName, "a value is required");
		}
		BigDecimal rounded = PlanningCalculator.scale2(value);
		if (rounded.signum() < 0) {
			throw invalidValue(fieldName, "it cannot be negative");
		}
		switch (fieldName) {
			case AVAILABLE_WEEKLY_HOURS -> {
				if (rounded.compareTo(PlanningCalculator.MAX_WEEKLY_HOURS) > 0) {
					throw invalidValue(fieldName, "a week has only 168 hours");
				}
			}
			case REQUIRED_GOAL_HOURS -> {
				if (rounded.compareTo(PlanningCalculator.MAX_HOURS_VALUE) > 0) {
					throw invalidValue(fieldName, "the maximum is 9999.99 hours per week");
				}
			}
			default -> {
				if (rounded.compareTo(PlanningCalculator.MAX_AMOUNT_VALUE) > 0) {
					throw invalidValue(fieldName, "the maximum is 9999999999.99");
				}
			}
		}
		return rounded;
	}

	private ApiException invalidValue(String fieldName, String reason) {
		return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCENARIO_VALUE",
				"Invalid value for " + fieldName + ": " + reason + ".");
	}

	private BigDecimal diff(BigDecimal scenario, BigDecimal baseline) {
		return PlanningCalculator.scale2(scenario.subtract(baseline));
	}

	private WhatIfScenario findOwned(UUID id) {
		UUID userId = currentUser.requireUserId();
		return scenarioRepository.findWithModificationsById(id)
				.filter(scenario -> scenario.getOwner().getId().equals(userId))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENARIO_NOT_FOUND", "What-If scenario not found."));
	}

	/** Loads an owned scenario under a row lock. The lock is owner-scoped, so another user's row is never locked. */
	private WhatIfScenario findOwnedForUpdate(UUID id) {
		UUID userId = currentUser.requireUserId();
		return scenarioRepository.findByIdAndOwnerIdForUpdate(id, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCENARIO_NOT_FOUND", "What-If scenario not found."));
	}

	private void requireNameAvailable(UUID ownerId, String name, UUID selfId) {
		boolean taken = selfId == null
				? scenarioRepository.existsByOwner_IdAndName(ownerId, name)
				: scenarioRepository.existsByOwner_IdAndNameAndIdNot(ownerId, name, selfId);
		if (taken) {
			throw nameTaken(name);
		}
	}

	private ApiException nameTaken(String name) {
		return new ApiException(HttpStatus.CONFLICT, "SCENARIO_NAME_TAKEN",
				"You already have a scenario named \"" + name + "\". Choose a different name.");
	}

	/**
	 * Saves and flushes so a unique-name violation raised by a concurrent writer surfaces here, as
	 * {@code SCENARIO_NAME_TAKEN}, instead of at commit time as an opaque conflict.
	 */
	private WhatIfScenario saveAndFlush(WhatIfScenario scenario) {
		try {
			return scenarioRepository.saveAndFlush(scenario);
		}
		catch (DataIntegrityViolationException e) {
			String cause = NestedExceptionUtils.getMostSpecificCause(e).getMessage();
			if (cause != null && cause.contains("what_if_scenarios_owner_name_unique")) {
				throw nameTaken(scenario.getName());
			}
			throw e;
		}
	}

	/**
	 * Makes the stored values equal {@code target}: fields not in it are deleted, new fields inserted, changed
	 * values updated. Also refreshes the scenario's in-memory list so the response reflects the new state.
	 *
	 * @return whether anything changed
	 */
	private boolean replaceModifications(WhatIfScenario scenario, List<ScenarioModification> current,
			Map<String, BigDecimal> target) {
		boolean changed = false;
		Map<String, ScenarioModification> byField = new LinkedHashMap<>();
		for (ScenarioModification existing : current) {
			if (target.containsKey(existing.getFieldName())) {
				byField.put(existing.getFieldName(), existing);
			}
			else {
				modificationRepository.delete(existing);
				changed = true;
			}
		}
		for (Map.Entry<String, BigDecimal> entry : target.entrySet()) {
			ScenarioModification modification = byField.get(entry.getKey());
			if (modification == null) {
				modification = new ScenarioModification();
				modification.setScenario(scenario);
				modification.setFieldName(entry.getKey());
				modification.setNumericValue(entry.getValue());
				modificationRepository.save(modification);
				byField.put(entry.getKey(), modification);
				changed = true;
			}
			else if (modification.getNumericValue().compareTo(entry.getValue()) != 0) {
				modification.setNumericValue(entry.getValue());
				changed = true;
			}
		}
		scenario.setModifications(new ArrayList<>(byField.values()));
		return changed;
	}
}
