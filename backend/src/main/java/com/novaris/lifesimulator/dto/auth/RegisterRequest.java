package com.novaris.lifesimulator.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
		@NotBlank @Size(max = 200) String fullName,
		@NotBlank @Email @Size(max = 320) String email,
		@NotBlank @Size(min = 12, max = 200) String password) {
}
