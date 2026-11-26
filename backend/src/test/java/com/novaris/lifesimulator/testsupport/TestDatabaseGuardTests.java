package com.novaris.lifesimulator.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.StandardEnvironment;

/**
 * Pure tests: no database connection is ever opened. They prove that the test suite cannot be pointed at the
 * protected {@code life_simulator} database through any URL form, and that the default is the test database.
 */
class TestDatabaseGuardTests {

	@ParameterizedTest
	@ValueSource(strings = {
			"jdbc:postgresql://localhost:5432/life_simulator",
			"jdbc:postgresql://localhost/life_simulator",
			"jdbc:postgresql://localhost:5432/LIFE_SIMULATOR",
			"jdbc:postgresql://localhost:5432/Life_Simulator?ssl=false",
			"jdbc:postgresql://localhost:5432/life_simulator/",
			"jdbc:postgresql://localhost:5432/life_simulator_test/../life_simulator",
			"jdbc:postgresql://localhost:5432/life_simulator%5Ftest",
			"jdbc:postgresql://localhost:5432/life_simulator_test%00",
			"jdbc:postgresql://localhost:5432/life_simulator_test?PGDBNAME=life_simulator",
			"jdbc:postgresql://localhost:5432/life_simulator_test?pgdbname=life_simulator",
			"jdbc:postgresql://localhost:5432/",
			"jdbc:postgresql://localhost:5432",
			"jdbc:postgresql://localhost:5432/postgres",
			"jdbc:postgresql://localhost:5432/life_simulator_prod",
			"jdbc:postgresql://localhost:5432/life_simulator_test_backup",
			"jdbc:postgresql://localhost:5432/test",
			"jdbc:h2:mem:life_simulator_test",
			"postgresql://localhost:5432/life_simulator_test",
			"jdbc:postgresql://localhost:5432/life simulator_test",
			"jdbc:postgresql://user:secret@localhost:5432/life_simulator"
	})
	@NullAndEmptySource
	void rejects_every_url_that_is_not_a_plain_test_database(String url) {
		assertThatThrownBy(() -> TestDatabaseGuard.requireTestDatabaseUrl(url))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("REFUSING TO RUN TESTS");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"jdbc:postgresql://localhost:5432/life_simulator_test",
			"jdbc:postgresql://127.0.0.1:5432/life_simulator_test",
			"jdbc:postgresql://localhost/life_simulator_test",
			"jdbc:postgresql://localhost:5432/life_simulator_test?sslmode=disable",
			"jdbc:postgresql://localhost:5432/life_simulator_migration_test",
			"jdbc:postgresql://db.internal:5432/ci_test"
	})
	void accepts_dedicated_test_databases(String url) {
		assertThat(TestDatabaseGuard.requireTestDatabaseUrl(url)).endsWith("_test");
	}

	@Test
	void the_default_target_is_the_test_database() {
		assertThat(TestDatabaseGuard.requireTestDatabaseUrl(TestDatabaseGuard.DEFAULT_TEST_URL))
				.isEqualTo("life_simulator_test");
	}

	@ParameterizedTest
	@ValueSource(strings = { "life_simulator", "LIFE_SIMULATOR", " life_simulator ", "postgres", "template1", "" })
	void rejects_server_reported_names_that_are_not_test_databases(String reported) {
		assertThatThrownBy(() -> TestDatabaseGuard.requireTestDatabaseName(reported, "server reported"))
				.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void error_message_never_leaks_a_password_query_parameter() {
		assertThatThrownBy(() -> TestDatabaseGuard
				.requireTestDatabaseUrl("jdbc:postgresql://localhost/life_simulator?user=a&password=hunter2"))
				.hasMessageNotContaining("hunter2");
	}

	@Test
	void environment_post_processor_always_installs_a_valid_test_url_regardless_of_the_application_default() {
		StandardEnvironment environment = new StandardEnvironment();
		new TestDatabaseEnvironmentPostProcessor().postProcessEnvironment(environment, new SpringApplication());

		String url = environment.getProperty("spring.datasource.url");
		assertThat(url).isNotNull();
		assertThat(TestDatabaseGuard.requireTestDatabaseUrl(url)).endsWith("_test");
		assertThat(environment.getPropertySources().iterator().next().getName())
				.isEqualTo(TestDatabaseEnvironmentPostProcessor.SOURCE_NAME);
	}
}
