package com.novaris.lifesimulator.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;
	/** Extra machine-readable members of the problem detail (for example the list of missing inputs). Never secrets. */
	private final Map<String, Object> properties = new LinkedHashMap<>();

	public ApiException(String code, String message) {
		this(HttpStatus.BAD_REQUEST, code, message);
	}

	public ApiException(HttpStatus status, String code, String message) {
		super(message);
		this.status = status;
		this.code = code;
	}

	public ApiException with(String name, Object value) {
		properties.put(name, value);
		return this;
	}

	public HttpStatus getStatus() { return status; }
	public String getCode() { return code; }
	public Map<String, Object> getProperties() { return properties; }
}
