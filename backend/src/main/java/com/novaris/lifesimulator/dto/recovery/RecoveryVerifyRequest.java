package com.novaris.lifesimulator.dto.recovery;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record RecoveryVerifyRequest(
		@NotBlank String recoverySession,
		@NotEmpty @Size(min = 3, max = 3) List<@Valid Answer> answers) {
	
	public record Answer(@NotBlank String questionId, @NotBlank String answer) {
	}
}