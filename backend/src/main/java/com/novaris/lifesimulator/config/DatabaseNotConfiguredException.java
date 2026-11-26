package com.novaris.lifesimulator.config;

/**
 * The application was started without an explicit database configuration. It carries only the names of the
 * settings, never their values, so it cannot leak a URL or a password into a log.
 */
public class DatabaseNotConfiguredException extends RuntimeException {

	private final String variable;

	public DatabaseNotConfiguredException(String variable, String reason) {
		super("The database is not configured: " + reason + " (" + variable + ").");
		this.variable = variable;
	}

	/** The environment variable the operator has to set, for example {@code LIFESIMULATOR_DB_URL}. */
	public String variable() {
		return variable;
	}
}
