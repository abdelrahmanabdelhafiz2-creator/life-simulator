package com.novaris.lifesimulator.dto.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisSummary;

/** Decision records, outcomes, accuracy and reports. Everything here belongs to the account that created it. */
public final class DecisionDtos {

	private DecisionDtos() {
	}

	public record DecisionRequest(
			@NotBlank @Size(max = 200) String title,
			@Size(max = 4000) String question,
			UUID entityId) {
	}

	public record DecideRequest(
			@NotBlank @Size(max = 200) String chosenAlternative,
			@Size(max = 4000) String rationale) {
	}

	/**
	 * metric: MONTHLY_INFLOW, MONTHLY_OUTFLOW, MONTHLY_BALANCE, WEEKLY_TIME_BALANCE, CONFLICT_COUNT or OBJECTIVE_COST.
	 * {@code planned} may be left out: it is then taken from the stored analysis of the chosen alternative when there is one.
	 */
	public record OutcomeRequest(
			@NotBlank @Size(max = 32) String metric,
			BigDecimal planned,
			@NotNull BigDecimal actual,
			@Size(max = 2000) String note) {
	}

	public record DecisionResponse(
			UUID id,
			UUID entityId,
			String title,
			String question,
			String status,
			String chosenAlternative,
			String rationale,
			Instant decidedAt,
			Instant createdAt,
			Instant updatedAt,
			long analysisCount,
			long outcomeCount) {
	}

	/** {@code error} is actual minus planned; it is null when no plan was recorded. */
	public record OutcomeResponse(UUID id, String metric, BigDecimal planned, BigDecimal actual, BigDecimal error, String note,
			Instant recordedAt, String plannedSource) {
	}

	public record AccuracyRow(String metric, int samples, BigDecimal meanAbsoluteError, BigDecimal bias) {
	}

	public record AccuracyResponse(int decisionsWithOutcomes, int comparableOutcomes, List<AccuracyRow> rows, List<String> notes) {
	}

	public record DecisionDetail(DecisionResponse decision, List<AnalysisSummary> analyses, List<OutcomeResponse> outcomes,
			AccuracyResponse accuracy) {
	}

	/* ---------- reports ---------- */

	public record ReportRow(String label, String value) {
	}

	public record ReportSection(String id, String title, List<ReportRow> rows, List<String> notes) {
	}

	/** A report is assembled from stored, verified results; it never recalculates anything. */
	public record ReportDocument(
			String title,
			String subject,
			String objective,
			String engineVersion,
			String promptVersion,
			Instant createdAt,
			List<ReportSection> sections,
			List<String> insights,
			List<String> assumptions,
			List<String> limitations) {
	}
}
