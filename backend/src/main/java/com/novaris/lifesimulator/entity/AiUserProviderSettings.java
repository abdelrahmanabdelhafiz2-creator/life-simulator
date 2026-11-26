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

/** One account's optional personal AI provider and its choice between the system and the personal provider. */
@Entity
@Table(name = "ai_user_provider_settings")
@Getter
@Setter
public class AiUserProviderSettings {

	@Id
	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	/** SYSTEM or PERSONAL. */
	@Column(name = "provider_mode", nullable = false, length = 16)
	private String providerMode = "SYSTEM";

	/** NONE (never switch silently) or SYSTEM (use the system provider when the personal one is unavailable). */
	@Column(name = "fallback_policy", nullable = false, length = 16)
	private String fallbackPolicy = "NONE";

	@Column(name = "provider_type", length = 24)
	private String providerType;

	@Column(name = "protocol", length = 32)
	private String protocol;

	@Column(name = "base_url", length = 500)
	private String baseUrl;

	@Column(name = "model", length = 200)
	private String model;

	/** AES-GCM ciphertext bound to the account id. Never serialized to an API response. */
	@Column(name = "api_key_encrypted")
	private String apiKeyEncrypted;

	@Column(name = "timeout_seconds", nullable = false)
	private int timeoutSeconds = 60;

	@CreationTimestamp
	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@UpdateTimestamp
	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;
}
