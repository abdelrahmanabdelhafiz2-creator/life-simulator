package com.novaris.lifesimulator.testsupport;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fails closed when a test would connect to anything other than a dedicated test database.
 *
 * <p>The protected database {@code life_simulator} must never be reachable from the test suite. The rule is a
 * strict whitelist, not a blacklist: the JDBC URL must have exactly the form
 * {@code jdbc:postgresql://host[:port]/<name>_test[?query]} where the database name contains only letters,
 * digits and underscores and ends in {@code _test}. Anything else (percent-encoded names, a missing name, the
 * {@code PGDBNAME} override, other drivers, or a name without the suffix) is rejected before a connection is
 * opened. After connecting, {@link #verifyConnectedDatabase(String, String, String)} asks the server which
 * database the session is really attached to and repeats the check.
 */
public final class TestDatabaseGuard {

	/** The only default target when no override is provided. */
	public static final String DEFAULT_TEST_URL = "jdbc:postgresql://localhost:5432/life_simulator_test";

	private static final String PROTECTED_DATABASE = "life_simulator";

	private static final Pattern ALLOWED_URL =
			Pattern.compile("^jdbc:postgresql://[A-Za-z0-9.\\-_,:\\[\\]]+/([A-Za-z0-9_]+_test)(\\?[^#]*)?$");

	private TestDatabaseGuard() {
	}

	/** Returns the validated database name, or throws {@link IllegalStateException}. */
	public static String requireTestDatabaseUrl(String jdbcUrl) {
		if (jdbcUrl == null || jdbcUrl.isBlank()) {
			throw refuse("no datasource URL is configured", jdbcUrl);
		}
		Matcher matcher = ALLOWED_URL.matcher(jdbcUrl.trim());
		if (!matcher.matches()) {
			throw refuse("the URL is not of the form jdbc:postgresql://host[:port]/<name>_test", jdbcUrl);
		}
		String query = matcher.group(2);
		if (query != null && query.toLowerCase(Locale.ROOT).contains("pgdbname")) {
			throw refuse("the PGDBNAME query override is not allowed", jdbcUrl);
		}
		return requireTestDatabaseName(matcher.group(1), jdbcUrl);
	}

	/** Validates a database name reported by the server or parsed from a URL. */
	public static String requireTestDatabaseName(String databaseName, String context) {
		String normalized = databaseName == null ? "" : databaseName.trim().toLowerCase(Locale.ROOT);
		if (normalized.equals(PROTECTED_DATABASE)) {
			throw refuse("'" + PROTECTED_DATABASE + "' is the protected database", context);
		}
		if (!normalized.endsWith("_test")) {
			throw refuse("database '" + databaseName + "' does not end in _test", context);
		}
		return databaseName.trim();
	}

	/**
	 * Opens one connection and checks {@code current_database()}. Only called after
	 * {@link #requireTestDatabaseUrl(String)} accepted the URL.
	 */
	public static String verifyConnectedDatabase(String jdbcUrl, String username, String password) {
		requireTestDatabaseUrl(jdbcUrl);
		try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password);
				Statement statement = connection.createStatement();
				ResultSet rows = statement.executeQuery("SELECT current_database()")) {
			rows.next();
			return requireTestDatabaseName(rows.getString(1), jdbcUrl);
		}
		catch (SQLException e) {
			throw new IllegalStateException("Cannot verify the test database target (" + sanitize(jdbcUrl) + "): "
					+ e.getMessage(), e);
		}
	}

	private static IllegalStateException refuse(String reason, String jdbcUrl) {
		return new IllegalStateException("REFUSING TO RUN TESTS: " + reason + " [" + sanitize(jdbcUrl)
				+ "]. Tests may only use a database whose name ends in _test (default life_simulator_test). "
				+ "Set LIFESIMULATOR_TEST_DB_URL to point at one.");
	}

	private static String sanitize(String jdbcUrl) {
		return jdbcUrl == null ? "null" : jdbcUrl.replaceAll("(?i)(password=)[^&]*", "$1***");
	}
}
