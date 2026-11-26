package com.novaris.lifesimulator.testsupport;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cleans all application data from a dedicated test database while preserving its complete schema, tables,
 * columns, constraints, sequences, and indexes.
 *
 * <p>Strict safety rules:
 * <ul>
 *   <li>The target database URL is validated with {@link TestDatabaseGuard#requireTestDatabaseUrl(String)}.</li>
 *   <li>The connected database name is checked via {@code current_database()} and must end in {@code _test}.</li>
 *   <li>The protected database {@code life_simulator} is rejected unconditionally before any SQL statement runs.</li>
 * </ul>
 */
public final class TestDatabaseCleaner {

	private static final Logger log = LoggerFactory.getLogger(TestDatabaseCleaner.class);
	private static final AtomicBoolean SHUTDOWN_HOOK_REGISTERED = new AtomicBoolean(false);

	private TestDatabaseCleaner() {
	}

	/**
	 * Truncates all public tables in the test database referenced by the given {@link DataSource}.
	 */
	public static void clean(DataSource dataSource) {
		if (dataSource == null) {
			return;
		}
		try (Connection connection = dataSource.getConnection()) {
			cleanConnection(connection);
		}
		catch (SQLException e) {
			throw new IllegalStateException("Failed to clean test database from DataSource: " + e.getMessage(), e);
		}
	}

	/**
	 * Connects to the test database and truncates all public tables.
	 */
	public static void clean(String jdbcUrl, String username, String password) {
		TestDatabaseGuard.requireTestDatabaseUrl(jdbcUrl);
		String databaseName = TestDatabaseGuard.verifyConnectedDatabase(jdbcUrl, username, password);
		TestDatabaseGuard.requireTestDatabaseName(databaseName, jdbcUrl);

		try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password)) {
			cleanConnection(connection);
		}
		catch (SQLException e) {
			throw new IllegalStateException("Failed to clean test database '" + databaseName + "': " + e.getMessage(), e);
		}
	}

	/**
	 * Registers a JVM shutdown hook that cleans the test database when the JVM process terminates,
	 * ensuring post-test cleanup even if the test execution was interrupted or failed.
	 */
	public static void registerShutdownHook(String jdbcUrl, String username, String password) {
		if (SHUTDOWN_HOOK_REGISTERED.compareAndSet(false, true)) {
			Runtime.getRuntime().addShutdownHook(new Thread(() -> {
				try {
					clean(jdbcUrl, username, password);
				}
				catch (Exception e) {
					log.debug("Shutdown hook test database cleanup completed with notice: {}", e.getMessage());
				}
			}, "test-database-cleanup-hook"));
		}
	}

	private static void cleanConnection(Connection connection) throws SQLException {
		try (Statement stmt = connection.createStatement()) {
			// Verify connected database name directly on the connection
			try (ResultSet rs = stmt.executeQuery("SELECT current_database()")) {
				if (!rs.next()) {
					throw new IllegalStateException("Cannot determine current_database()");
				}
				String dbName = rs.getString(1);
				TestDatabaseGuard.requireTestDatabaseName(dbName, "cleanConnection");
			}

			// Discover all public base tables dynamically
			List<String> tables = new ArrayList<>();
			try (ResultSet rs = stmt.executeQuery(
					"SELECT tablename FROM pg_tables WHERE schemaname = 'public' ORDER BY tablename")) {
				while (rs.next()) {
					String tbl = rs.getString(1);
					tables.add("\"" + tbl.replace("\"", "\"\"") + "\"");
				}
			}

			if (!tables.isEmpty()) {
				String truncateSql = "TRUNCATE TABLE " + String.join(", ", tables) + " RESTART IDENTITY CASCADE";
				stmt.execute(truncateSql);
				log.debug("Truncated {} tables in test database", tables.size());
			}
		}
	}
}
