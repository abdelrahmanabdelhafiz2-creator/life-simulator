package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** An immutable record of one analysis: the plan that ran, the verified results and the explanation. */
@Entity
@Table(name = "analysis_runs")
@Getter
@Setter
public class AnalysisRun {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "decision_id", updatable = false)
	private UUID decisionId;

	@Column(name = "entity_id", updatable = false)
	private UUID entityId;

	@Column(name = "version", nullable = false, updatable = false)
	private int version = 1;

	@Column(name = "objective", updatable = false)
	private String objective;

	@Column(name = "capability", length = 48, updatable = false)
	private String capability;

	/** AI, DETERMINISTIC_DEFAULT, DIRECT or DECISION_INPUT. */
	@Column(name = "plan_source", nullable = false, length = 24, updatable = false)
	private String planSource;

	@Column(name = "provider_label", length = 200, updatable = false)
	private String providerLabel;

	@Column(name = "engine_version", nullable = false, length = 20, updatable = false)
	private String engineVersion;

	@Column(name = "input_hash", nullable = false, length = 64, updatable = false)
	private String inputHash;

	@Column(name = "plan_json", nullable = false, updatable = false)
	private String planJson;

	@Column(name = "results_json", nullable = false, updatable = false)
	private String resultsJson;

	@Column(name = "narrative_json", updatable = false)
	private String narrativeJson;

	/** SHA-256 of the engine input (the model and what is known about it) this analysis ran on. Compared with the current one to tell if the result is outdated. */
	@Column(name = "model_hash", length = 64, updatable = false)
	private String modelHash;

	/** The decision sheet this analysis was made from, when it was made from one. */
	@Column(name = "decision_input_id", updatable = false)
	private UUID decisionInputId;

	@Column(name = "decision_input_version", updatable = false)
	private Long decisionInputVersion;

	/** The exact decision-input snapshot (every field and item, as JSON) this analysis ran on. Never updated. */
	@Column(name = "input_snapshot_json", columnDefinition = "text", updatable = false)
	private String inputSnapshotJson;

	/** The id the browser generated for the Analyze now click; a repeat of the same click returns this analysis. */
	@Column(name = "client_request_id", updatable = false)
	private UUID clientRequestId;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;
}
