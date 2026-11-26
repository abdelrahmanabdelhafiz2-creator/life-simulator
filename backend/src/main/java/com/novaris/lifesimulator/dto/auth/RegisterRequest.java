package com.novaris.lifesimulator.dto.auth;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
		@NotBlank @Size(max = 200) String fullName,
		@NotBlank @Email @Size(max = 320) String email,
		@NotBlank @Size(min = 12, max = 200) String password,
		@NotNull @Size(min = 3, max = 3) List<@Valid SecurityQuestionInput> securityQuestions) {

	public record SecurityQuestionInput(
			@NotBlank @Size(max = 64) String questionId,
			@NotBlank @Size(max = 200) String answer) {
	}
}
