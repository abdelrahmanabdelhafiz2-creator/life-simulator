package com.novaris.lifesimulator.dto.budget;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record BudgetEntryResponse(UUID id, String title, BigDecimal amount, String frequency, String category,
		Instant createdAt, Instant updatedAt) {
}
