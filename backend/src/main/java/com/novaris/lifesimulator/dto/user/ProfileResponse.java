package com.novaris.lifesimulator.dto.user;

import java.time.Instant;
import java.util.UUID;

public record ProfileResponse(UUID userId, String email, String fullName, String planningFocus,
		Instant createdAt, Instant updatedAt) {
}
