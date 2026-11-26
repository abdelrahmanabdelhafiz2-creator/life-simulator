package com.novaris.lifesimulator.dto.security;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

public record SaveSecurityQuestionsRequest(
		@NotBlank String currentPassword,
		@NotEmpty @Size(min = 3, max = 3) List<@Valid QuestionAnswer> questions) {
	
	public record QuestionAnswer(@NotBlank String questionId, @NotBlank String answer) {
	}
}
