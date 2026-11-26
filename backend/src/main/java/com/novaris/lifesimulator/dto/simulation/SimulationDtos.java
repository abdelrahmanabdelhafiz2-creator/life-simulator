package com.novaris.lifesimulator.dto.simulation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;

/**
 * Results of the universal deterministic simulation engine. Every number is an exact {@link BigDecimal} produced by
 * Java code; none of them is ever produced or altered by a language model. Each result carries the assumptions it
 * rests on and the warnings found, so a reader can see what the figures do and do not mean.
 */
public final class SimulationDtos {

	private SimulationDtos() {
	}

	/** The figures of one state of the plan. Time is weekly effort hours; money is per month. */
	public record Metrics(
			BigDecimal weeklyCapacity,
			BigDecimal committed,
			BigDecimal available,
			BigDecimal required,
			BigDecimal timeBalance,
			BigDecimal highPriorityRequired,
			BigDecimal monthlyInflow,
			BigDecimal monthlyOutflow,
			BigDecimal monthlyBalance,
			BigDecimal reserveTarget,
			BigDecimal reserveGap,
			BigDecimal activeObjectiveCost,
			int activeObjectiveCount,
			int conflictCount) {
	}

	/** Scenario minus baseline. */
	public record Deltas(
			BigDecimal available,
			BigDecimal required,
			BigDecimal timeBalance,
			BigDecimal monthlyInflow,
			BigDecimal monthlyOutflow,
			BigDecimal monthlyBalance,
			BigDecimal reserveGap,
			BigDecimal activeObjectiveCost,
			int conflictCount) {
	}

	public record ChangeView(String type, String target, String name, BigDecimal value, String priority, LocalDate date,
			Integer effectiveMonth) {
	}

	public record ScenarioOutcome(
			String name,
			List<ChangeView> changes,
			Metrics metrics,
			Deltas deltas,
			List<ConflictResponse> conflicts,
			List<ConflictResponse> resolvedConflicts,
			List<ConflictResponse> addedConflicts,
			List<String> warnings) {
	}

	/**
	 * Whether one figure or finding can be calculated from what was supplied. AVAILABLE: every input it needs is known.
	 * PARTIAL: it is calculated from the known part only (a lower or upper bound, as the reason says). UNAVAILABLE: an input
	 * it needs is unknown, so no figure is shown rather than a made-up one.
	 */
	public record MetricStatus(String key, String label, String status, String reason, List<String> needs) {
	}

	/**
	 * What the engine could and could not calculate for one state of the plan. The counts are plain counts of metrics, not
	 * a probability or a score: they say how much of the picture the supplied data covers, nothing more.
	 */
	public record DataCoverage(
			List<MetricStatus> metrics,
			List<String> unknownInputs,
			List<String> assumptions,
			int available,
			int partial,
			int unavailable) {
	}

	public record SimulationResult(
			String engineVersion,
			LocalDate analysisDate,
			String entityKind,
			String entityName,
			Metrics baseline,
			List<ConflictResponse> baselineConflicts,
			List<ScenarioOutcome> scenarios,
			List<String> assumptions,
			List<String> warnings,
			DataCoverage coverage) {
	}

	/* ---------- long-term trajectory ---------- */

	/**
	 * State after {@code month} months. {@code cashBalance} accumulates the monthly balance on top of the opening
	 * balance; {@code fundedBalance} subtracts the one-time cost of every active objective whose target date has
	 * been reached.
	 */
	public record TrajectoryPeriod(
			int month,
			LocalDate date,
			BigDecimal monthlyBalance,
			BigDecimal cashBalance,
			BigDecimal dueObjectiveCosts,
			BigDecimal fundedBalance,
			BigDecimal timeBalance,
			int conflictCount) {
	}

	public record ObjectiveOutlook(
			String id,
			String name,
			LocalDate targetDate,
			int dueMonth,
			BigDecimal cost,
			Boolean fundedAtDue,
			Boolean timeFeasibleAtDue,
			String note) {
	}

	public record TrajectoryResult(
			String engineVersion,
			int months,
			BigDecimal openingBalance,
			boolean openingBalanceAssumed,
			List<TrajectoryPeriod> periods,
			Integer firstTimeDeficitMonth,
			Integer firstFundingShortfallMonth,
			Map<String, Integer> firstConflictMonthByType,
			BigDecimal endingFundedBalance,
			List<ObjectiveOutlook> objectiveOutlook,
			List<String> assumptions,
			List<String> warnings) {
	}

	/* ---------- risk and uncertainty ---------- */

	/** One input moved by {@code percent} in one direction, with the effect on the plan. */
	public record SensitivityRow(
			String driver,
			BigDecimal percent,
			String direction,
			BigDecimal monthlyBalanceDelta,
			BigDecimal timeBalanceDelta,
			int conflictDelta,
			List<String> newConflictTypes) {
	}

	/** How far an input can move before something breaks. {@code value} null means it cannot break the plan this way. */
	public record Margin(String name, String description, BigDecimal value, String unit) {
	}

	public record RiskItem(
			String id,
			String name,
			BigDecimal probability,
			BigDecimal monthlyImpact,
			BigDecimal weeklyHoursImpact,
			BigDecimal expectedMonthlyImpact,
			BigDecimal expectedWeeklyHoursImpact,
			String note) {
	}

	/** Exposure of the risks that someone gave a probability for. Risks without a probability are listed, not guessed. */
	public record RiskRegister(
			List<RiskItem> items,
			BigDecimal expectedMonthlyBalance,
			BigDecimal worstCaseMonthlyBalance,
			BigDecimal expectedTimeBalance,
			BigDecimal worstCaseTimeBalance,
			boolean complete) {
	}

	public record Percentiles(BigDecimal p10, BigDecimal p50, BigDecimal p90) {
	}

	public record UncertainInputView(String driver, BigDecimal min, BigDecimal mode, BigDecimal max) {
	}

	public record SamplingResult(
			int samples,
			long seed,
			String method,
			List<UncertainInputView> inputs,
			Percentiles monthlyBalance,
			Percentiles timeBalance,
			BigDecimal probabilityBalanceBelowReserve,
			BigDecimal probabilityTimeDeficit) {
	}

	public record RiskResult(
			String engineVersion,
			List<SensitivityRow> sensitivity,
			List<String> moneyDriversByImpact,
			List<String> timeDriversByImpact,
			List<Margin> margins,
			RiskRegister register,
			SamplingResult sampling,
			List<String> assumptions,
			List<String> warnings) {
	}

	/* ---------- goal prioritization ---------- */

	public record RankedObjective(
			String id,
			String name,
			String priority,
			String status,
			LocalDate targetDate,
			BigDecimal weeklyHours,
			BigDecimal cost,
			BigDecimal score,
			int rank,
			String decision,
			String reason) {
	}

	public record PrioritizationResult(
			String engineVersion,
			String method,
			BigDecimal availableHours,
			BigDecimal selectedHours,
			BigDecimal fundingLimit,
			String fundingBasis,
			BigDecimal selectedCost,
			BigDecimal selectedScore,
			List<RankedObjective> objectives,
			List<String> assumptions,
			List<String> warnings) {
	}

	/* ---------- multi-criteria decision comparison ---------- */

	public record CriterionScore(String criterion, BigDecimal rawValue, BigDecimal normalized, BigDecimal weight,
			BigDecimal contribution) {
	}

	public record AlternativeScore(
			String name,
			BigDecimal totalScore,
			int rank,
			List<CriterionScore> criteria,
			Metrics metrics,
			List<String> newConflictTypes,
			List<String> resolvedConflictTypes) {
	}

	public record DecisionComparison(
			String engineVersion,
			List<AlternativeScore> ranking,
			String highestScoring,
			Map<String, String> bestPerCriterion,
			List<String> tradeOffs,
			boolean rankingStable,
			List<String> rankingChangesWhen,
			Map<String, BigDecimal> weights,
			List<String> assumptions,
			List<String> warnings) {
	}
}
