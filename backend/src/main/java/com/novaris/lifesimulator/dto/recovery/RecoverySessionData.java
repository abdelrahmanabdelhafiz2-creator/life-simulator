package com.novaris.lifesimulator.dto.recovery;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Immutable session data stored in the Servlet HttpSession during password recovery.
 * Provides thread-safe single-attempt consumption semantics to protect against replay and race conditions.
 */
public class RecoverySessionData implements Serializable {

	private static final long serialVersionUID = 1L;

	private final UUID userId;
	private final boolean synthetic;
	private final String normalizedIdentifier;
	private final Instant createdAt;
	private final AtomicBoolean consumed;

	public RecoverySessionData(UUID userId, boolean synthetic, String normalizedIdentifier) {
		this.userId = userId;
		this.synthetic = synthetic;
		this.normalizedIdentifier = normalizedIdentifier;
		this.createdAt = Instant.now();
		this.consumed = new AtomicBoolean(false);
	}

	public UUID getUserId() {
		return userId;
	}

	public boolean isSynthetic() {
		return synthetic;
	}

	public String getNormalizedIdentifier() {
		return normalizedIdentifier;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	/**
	 * Atomically marks the session as consumed.
	 *
	 * @return true if the caller was the first to consume this session; false if already consumed.
	 */
	public boolean tryConsume() {
		return consumed.compareAndSet(false, true);
	}

	public boolean isConsumed() {
		return consumed.get();
	}
}
