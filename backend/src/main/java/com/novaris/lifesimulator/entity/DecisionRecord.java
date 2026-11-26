package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "decision_records")
@Getter
@Setter
public class DecisionRecord {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "entity_id")
	private UUID entityId;

	@Column(name = "title", nullable = false, length = 200)
	private String title;

	@Column(name = "question")
	private String question;

	/** OPEN, DECIDED, REVIEWED or ARCHIVED. */
	@Column(name = "status", nullable = false, length = 16)
	private String status = "OPEN";

	@Column(name = "chosen_alternative", length = 200)
	private String chosenAlternative;

	@Column(name = "rationale")
	private String rationale;

	@Column(name = "decided_at")
	private Instant decidedAt;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
