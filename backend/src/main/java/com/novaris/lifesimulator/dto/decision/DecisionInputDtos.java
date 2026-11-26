package com.novaris.lifesimulator.dto.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The decision input sheet as the API shows and accepts it. A value that is not known is never a zero: its
 * {@code state} says UNKNOWN, NOT_APPLICABLE or NOT_SUPPLIED and its figure is null.
 */
public final class DecisionInputDtos {

	private DecisionInputDtos() {
	}

	/** One field. {@code state} is KNOWN, UNKNOWN, NOT_APPLICABLE or NOT_SUPPLIED (nothing recorded yet). */
	public record FieldView(
			String key,
			String label,
			String unit,
			String type,
			String state,
			BigDecimal number,
			String text,
			LocalDate date,
			String certainty,
			String source,
			String evidence,
			Instant updatedAt,
			Long writtenVersion,
			List<String> allowed,
			String help) {
	}

	public record ItemView(UUID id, String kind, String name, List<FieldView> fields) {
	}

	public record ConflictView(
			UUID id,
			UUID itemId,
			String itemLabel,
			String fieldKey,
			String fieldLabel,
			String currentText,
			String proposedText,
			String reason,
			Instant createdAt) {
	}

	/** The state of one extraction run, for the "not synchronised yet" notice and the retry button. */
	public record RunView(
			UUID id,
			UUID messageId,
			String status,
			int attempts,
			String errorCode,
			String errorMessage,
			int changesApplied,
			int conflictsOpened,
			int rejectedCount,
			Instant updatedAt) {
	}

	public record SyncView(int pending, int failed, int synchronised, List<RunView> problems) {
	}

	public record SnapshotView(
			UUID id,
			UUID conversationId,
			long version,
			String objective,
			String objectiveSource,
			String decisionType,
			List<String> decisionTypes,
			List<FieldView> fields,
			List<ItemView> items,
			List<ConflictView> conflicts,
			SyncView sync,
			DataCoverage coverage,
			List<String> notes,
			boolean canAnalyze,
			Instant updatedAt,
			String currencyCode,
			AnalysisReadiness readiness) {

		public SnapshotView(UUID id, UUID conversationId, long version, String objective, String objectiveSource, String decisionType,
				List<String> decisionTypes, List<FieldView> fields, List<ItemView> items, List<ConflictView> conflicts, SyncView sync,
				DataCoverage coverage, List<String> notes, boolean canAnalyze, Instant updatedAt) {
			this(id, conversationId, version, objective, objectiveSource, decisionType, decisionTypes, fields, items, conflicts, sync, coverage,
					notes, canAnalyze, updatedAt, null, null);
		}
	}

	/** One input the engine operation needs: its key, its label, whether it is satisfied and why it matters. */
	public record RequiredInput(String key, String label, String state, boolean satisfied, String why) {
	}

	/**
	 * Whether Analyze now can run, from the real input contract of the engine operation the decision needs.
	 * {@code contract}: the operation (SAVINGS_GOAL, or GENERAL_PARTIAL when any recorded figure is enough for a partial
	 * analysis). {@code status}: NOTHING_RECORDED, NEEDS_INFORMATION or READY. {@code missing} lists what blocks it.
	 */
	public record AnalysisReadiness(String contract, String status, boolean ready, List<RequiredInput> required, List<RequiredInput> missing,
			String message) {
	}

	/** One edit made by the user in the table. {@code action}: SET, MARK_UNKNOWN, MARK_NOT_APPLICABLE or CLEAR. */
	public record FieldEdit(
			UUID itemId,
			@NotNull @Size(max = 40) String field,
			@NotNull @Size(max = 24) String action,
			BigDecimal number,
			@Size(max = 500) String text,
			LocalDate date,
			@Size(max = 16) String certainty) {
	}

	public record ItemAdd(@NotNull @Size(max = 16) String kind, @NotNull @Size(max = 200) String name) {
	}

	/**
	 * A set of manual edits applied together. {@code expectedVersion} is the sheet version the user was looking at: if the
	 * sheet has changed since (a message was just understood, or another tab edited it), nothing is applied and the call
	 * answers 409 so no newer value is overwritten by an older view.
	 */
	public record ManualUpdate(
			@NotNull Long expectedVersion,
			@Size(max = 2000) String objective,
			Boolean clearObjective,
			@Size(max = 24) String decisionType,
			@Size(max = 80) List<@jakarta.validation.Valid FieldEdit> edits,
			@Size(max = 20) List<@jakarta.validation.Valid ItemAdd> addItems,
			@Size(max = 20) List<UUID> removeItems,
			@Size(max = 3) String currencyCode,
			Boolean clearCurrency) {

		public ManualUpdate(Long expectedVersion, String objective, Boolean clearObjective, String decisionType, List<FieldEdit> edits,
				List<ItemAdd> addItems, List<UUID> removeItems) {
			this(expectedVersion, objective, clearObjective, decisionType, edits, addItems, removeItems, null, null);
		}
	}

	public record ConflictResolution(@NotNull @Size(max = 12) String resolution, Long expectedVersion) {
	}

	public record EventView(
			UUID id,
			String itemLabel,
			String fieldKey,
			String action,
			String oldText,
			String newText,
			String source,
			long sheetVersion,
			Instant createdAt) {
	}
}
