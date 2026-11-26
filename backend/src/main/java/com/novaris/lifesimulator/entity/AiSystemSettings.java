package com.novaris.lifesimulator.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** The single administrator-edited override of the environment's system AI provider (row id is always 1). */
@Entity
@Table(name = "ai_system_settings")
@Getter
@Setter
public class AiSystemSettings {

	public static final short SINGLETON_ID = 1;

	@Id
	@Column(name = "id", nullable = false)
	private Short id = SINGLETON_ID;

	@Column(name = "provider_type", nullable = false, length = 24)
	private String providerType;

	@Column(name = "protocol", nullable = false, length = 32)
	private String protocol;

	@Column(name = "base_url", length = 500)
	private String baseUrl;

	@Column(name = "model", length = 200)
	private String model;

	/** AES-GCM ciphertext. Never serialized to an API response. */
	@Column(name = "api_key_encrypted")
	private String apiKeyEncrypted;

	@Column(name = "timeout_seconds", nullable = false)
	private int timeoutSeconds = 60;

	@Column(name = "updated_by_user_id")
	private UUID updatedByUserId;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
