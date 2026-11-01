package com.novaris.lifesimulator.exception;

import java.util.Map;

import jakarta.validation.ConstraintViolationException;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.AuthenticationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

	@ExceptionHandler(ApiException.class)
	ProblemDetail handleApi(ApiException exception) {
		ProblemDetail detail = ProblemDetail.forStatusAndDetail(exception.getStatus(), exception.getMessage());
		detail.setProperty("code", exception.getCode());
		return detail;
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handleValidation(MethodArgumentNotValidException exception) {
		ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed.");
		detail.setProperty("code", "VALIDATION_FAILED");
		detail.setProperty("errors", exception.getBindingResult().getFieldErrors().stream()
				.collect(java.util.stream.Collectors.toMap(error -> error.getField(),
						error -> error.getDefaultMessage(), (first, ignored) -> first)));
		return detail;
	}

	@ExceptionHandler(ConstraintViolationException.class)
	ProblemDetail handleConstraint(ConstraintViolationException exception) {
		ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed.");
		detail.setProperty("code", "VALIDATION_FAILED");
		detail.setProperty("errors", Map.of("request", exception.getMessage()));
		return detail;
	}

	@ExceptionHandler(AuthenticationException.class)
	ProblemDetail handleAuthentication(AuthenticationException exception) {
		ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid credentials.");
		detail.setProperty("code", "INVALID_CREDENTIALS");
		return detail;
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	ProblemDetail handleConflict(DataIntegrityViolationException exception) {
		ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"Unable to complete the requested operation.");
		detail.setProperty("code", "CONFLICT");
		return detail;
	}
}
