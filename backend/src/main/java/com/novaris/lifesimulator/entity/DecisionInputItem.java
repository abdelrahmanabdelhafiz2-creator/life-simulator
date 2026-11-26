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

/** Something the user has or is weighing: a commitment, objective, risk, alternative, constraint or circumstance. */
@Entity
@Table(name = "decision_input_items")
@Getter
@Setter
public class DecisionInputItem {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "decision_input_id", nullable = false, updatable = false)
	private UUID decisionInputId;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	@Column(name = "kind", nullable = false, length = 16, updatable = false)
	private String kind;

	@Column(name = "name", nullable = false, length = 200)
	private String name;

	@Column(name = "created_version", nullable = false, updatable = false)
	private long createdVersion;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
