package com.novaris.lifesimulator.dto.user;

import jakarta.validation.constraints.NotBlank;

public record DeleteAccountRequest(
		@NotBlank String currentPassword,
		@NotBlank String confirmation) {
}

