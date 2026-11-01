package com.novaris.lifesimulator.dto.recovery;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ResetPasswordRequest(
		@NotBlank String resetToken,
		@NotBlank @Size(min = 12, max = 200) String newPassword) {
}