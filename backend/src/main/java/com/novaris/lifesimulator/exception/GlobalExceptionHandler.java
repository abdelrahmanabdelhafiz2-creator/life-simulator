package com.novaris.lifesimulator.exception;

import java.sql.SQLException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.novaris.lifesimulator.config.RequestCorrelationFilter;

@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	private static final Pattern CONSTRAINT_NAME = Pattern.compile("constraint \"([A-Za-z0-9_]+)\"");

	@ExceptionHandler(ApiException.class)
	ProblemDetail handleApi(ApiException exception) {
		log.warn("api_exception code={} status={} message={}",
				exception.getCode(), exception.getStatus().value(), exception.getMessage());
		ProblemDetail detail = enrich(ProblemDetail.forStatusAndDetail(exception.getStatus(), exception.getMessage()), exception.getCode());
		exception.getProperties().forEach(detail::setProperty);
		return detail;
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ProblemDetail handleValidation(MethodArgumentNotValidException exception) {
		Map<String, String> fieldErrors = exception.getBindingResult().getFieldErrors().stream()
				.collect(Collectors.toMap(error -> error.getField(),
						error -> error.getDefaultMessage() == null ? "Invalid value" : error.getDefaultMessage(),
						(first, ignored) -> first));
		log.debug("validation_failed fields={}", fieldErrors.keySet());
		ProblemDetail detail = enrich(
				ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed."),
				"VALIDATION_FAILED");
		detail.setProperty("errors", fieldErrors);
		return detail;
	}

	@ExceptionHandler(ConstraintViolationException.class)
	ProblemDetail handleConstraint(ConstraintViolationException exception) {
		ProblemDetail detail = enrich(
				ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed."),
				"VALIDATION_FAILED");
		detail.setProperty("errors", Map.of("request", exception.getMessage()));
		return detail;
	}

	@ExceptionHandler({MethodArgumentTypeMismatchException.class, HttpMessageNotReadableException.class})
	ProblemDetail handleBadRequest(Exception exception) {
		log.debug("bad_request type={} message={}", exception.getClass().getSimpleName(), exception.getMessage());
		return enrich(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request payload or parameter."),
				"BAD_REQUEST");
	}

	/**
	 * Nothing in the application throws {@link IllegalArgumentException} on purpose, so this is either bad input that
	 * reached a library or an internal bug. The status stays 400 for compatibility, but the occurrence is logged at
	 * WARN (type and message, no stack trace) so it is no longer invisible.
	 */
	@ExceptionHandler(IllegalArgumentException.class)
	ProblemDetail handleIllegalArgument(IllegalArgumentException exception) {
		log.warn("illegal_argument type={} message={}", exception.getClass().getSimpleName(), exception.getMessage());
		return enrich(ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request payload or parameter."),
				"BAD_REQUEST");
	}

	/**
	 * Errors that Spring MVC raises for a bad request (unknown URL, wrong method, unsupported or unacceptable media
	 * type, missing parameter or header, method-parameter validation). They are client errors and implement
	 * {@link ErrorResponse}, so they keep their own status code and headers (for example {@code Allow} on a 405).
	 * Without this handler the catch-all below turns them into {@code 500 INTERNAL_ERROR}.
	 */
	@ExceptionHandler({
			NoResourceFoundException.class,
			NoHandlerFoundException.class,
			HttpRequestMethodNotSupportedException.class,
			HttpMediaTypeNotSupportedException.class,
			HttpMediaTypeNotAcceptableException.class,
			ServletRequestBindingException.class,
			MissingServletRequestPartException.class,
			HandlerMethodValidationException.class})
	ResponseEntity<ProblemDetail> handleFrameworkClientError(Exception exception) {
		ErrorResponse response = (ErrorResponse) exception;
		HttpStatus status = HttpStatus.resolve(response.getStatusCode().value());
		String code = status == null ? "BAD_REQUEST" : status.name();
		log.debug("client_error type={} status={} message={}", exception.getClass().getSimpleName(),
				response.getStatusCode().value(), exception.getMessage());
		return ResponseEntity.status(response.getStatusCode())
				.headers(response.getHeaders())
				.contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.body(enrich(response.getBody(), code));
	}

	@ExceptionHandler(AuthenticationException.class)
	ProblemDetail handleAuthentication(AuthenticationException exception) {
		log.info("authentication_failed reason={}", exception.getClass().getSimpleName());
		return enrich(ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid credentials."),
				"INVALID_CREDENTIALS");
	}

	@ExceptionHandler(AccessDeniedException.class)
	ProblemDetail handleAccessDenied(AccessDeniedException exception) {
		return enrich(ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Access denied."), "FORBIDDEN");
	}

	@ExceptionHandler(DataIntegrityViolationException.class)
	ProblemDetail handleConflict(DataIntegrityViolationException exception) {
		// Log the SQLState and the constraint name only. The full database message contains the offending values.
		log.warn("data_integrity_violation sqlState={} constraint={}", sqlState(exception), constraintName(exception));
		return enrich(
				ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Unable to complete the requested operation."),
				"CONFLICT");
	}

	@ExceptionHandler(Exception.class)
	ProblemDetail handleUnexpected(Exception exception) {
		log.error("unhandled_exception type={} message={}",
				exception.getClass().getName(), exception.getMessage(), exception);
		return enrich(ProblemDetail.forStatusAndDetail(
				HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected server error occurred."),
				"INTERNAL_ERROR");
	}

	private static String sqlState(Throwable exception) {
		for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && sql.getSQLState() != null) {
				return sql.getSQLState();
			}
			if (cause.getCause() == cause) {
				break;
			}
		}
		return "unknown";
	}

	private static String constraintName(Throwable exception) {
		String message = NestedExceptionUtils.getMostSpecificCause(exception).getMessage();
		if (message != null) {
			Matcher matcher = CONSTRAINT_NAME.matcher(message);
			if (matcher.find()) {
				return matcher.group(1);
			}
		}
		return "unknown";
	}

	private ProblemDetail enrich(ProblemDetail detail, String code) {
		detail.setProperty("code", code);
		String requestId = MDC.get(RequestCorrelationFilter.MDC_KEY);
		if (requestId != null) {
			detail.setProperty("requestId", requestId);
		}
		return detail;
	}
}
