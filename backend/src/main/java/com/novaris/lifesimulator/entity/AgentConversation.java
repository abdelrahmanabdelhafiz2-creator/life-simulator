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
@Table(name = "agent_conversations")
@Getter
@Setter
public class AgentConversation {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.RANDOM)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "owner_user_id", nullable = false, updatable = false)
	private UUID ownerUserId;

	/** Null means the user's own (individual) plan. */
	@Column(name = "entity_id")
	private UUID entityId;

	@Column(name = "title", nullable = false, length = 200)
	private String title = "New conversation";

	/** The Master Prompt version this conversation was initialised with (the prompt itself is sent with every model request). */
	@Column(name = "master_prompt_version", length = 20)
	private String masterPromptVersion;

	@Column(name = "initialized_at")
	private Instant initializedAt;

	/** SHA-256 of the Master Prompt text the conversation was initialised with (changes with any wording change). */
	@Column(name = "master_prompt_fingerprint", length = 64)
	private String masterPromptFingerprint;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
