package com.novaris.lifesimulator.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TestDatabaseCleanerTests {

	@ParameterizedTest
	@ValueSource(strings = {
			"jdbc:postgresql://localhost:5432/life_simulator",
			"jdbc:postgresql://localhost:5432/LIFE_SIMULATOR",
			"jdbc:postgresql://localhost:5432/prod_db",
			"jdbc:postgresql://localhost:5432/test"
	})
	void refuses_cleaning_non_test_or_protected_databases(String unsafeUrl) {
		assertThatThrownBy(() -> TestDatabaseCleaner.clean(unsafeUrl, "postgres", "postgres"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("REFUSING TO RUN TESTS");
	}

	@Test
	void cleans_test_database_leaving_zero_rows_and_intact_schema() throws Exception {
		String url = System.getenv("LIFESIMULATOR_TEST_DB_URL");
		if (url == null || url.isBlank()) {
			url = TestDatabaseGuard.DEFAULT_TEST_URL;
		}
		String user = System.getenv("LIFESIMULATOR_TEST_DB_USERNAME");
		if (user == null || user.isBlank()) {
			user = "postgres";
		}
		String pass = System.getenv("LIFESIMULATOR_TEST_DB_PASSWORD");
		if (pass == null) {
			pass = System.getenv("LIFESIMULATOR_DB_PASSWORD");
		}
		if (pass == null) {
			pass = "";
		}

		// Perform test database cleanup
		TestDatabaseCleaner.clean(url, user, pass);

		// Verify that all tables exist and all are empty
		try (Connection conn = DriverManager.getConnection(url, user, pass);
				Statement stmt = conn.createStatement()) {

			try (ResultSet rs = stmt.executeQuery(
					"SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'")) {
				rs.next();
				int tableCount = rs.getInt(1);
				assertThat(tableCount).isEqualTo(32);
			}

			try (ResultSet rs = stmt.executeQuery("""
					SELECT count(*) FROM (
						SELECT table_name FROM information_schema.tables
						WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
						AND (xpath('/row/cnt/text()', query_to_xml(format('select count(*) as cnt from %I', table_name), false, true, '')))[1]::text::int > 0
					) t
					""")) {
				rs.next();
				int populatedTables = rs.getInt(1);
				assertThat(populatedTables).isZero();
			}
		}
	}
}
