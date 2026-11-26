package com.novaris.lifesimulator.dto.budget;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record BudgetEntryResponse(
		UUID id,
		String title,
		BigDecimal amount,
		String frequency,
		String category,
		LocalDate entryDate,
		Instant createdAt,
		Instant updatedAt) {

	public BudgetEntryResponse(UUID id, String title, BigDecimal amount, String frequency, String category,
			Instant createdAt, Instant updatedAt) {
		this(id, title, amount, frequency, category, LocalDate.now(), createdAt, updatedAt);
	}
}
