package com.novaris.lifesimulator.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.Ordered;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import com.novaris.lifesimulator.testsupport.TestDatabaseEnvironmentPostProcessor;

/**
 * The application must refuse to start without an explicit database, before anything is opened. These tests drive the
 * production guard and failure analyzer directly, on an environment built from the real {@code application.yaml}
 * plus only the variables a test passes in (never this machine's own variables). No database, no Spring context.
 */
class DatabaseConfigurationGuardTests {

	private static StandardEnvironment environment(Map<String, Object> variables) throws IOException {
		StandardEnvironment env = new StandardEnvironment();
		env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yaml"))
				.forEach(source -> env.getPropertySources().addLast(source));
		if (!variables.isEmpty()) {
			env.getPropertySources().addFirst(new MapPropertySource("variables", variables));
		}
		return env;
	}

	private static void run(StandardEnvironment env) {
		new DatabaseConfigurationGuard().postProcessEnvironment(env, null);
	}

	@Test
	void nothing_configured_is_refused_and_the_url_variable_is_named() throws IOException {
		StandardEnvironment env = environment(Map.of());

		assertThatThrownBy(() -> run(env))
				.isInstanceOfSatisfying(DatabaseNotConfiguredException.class, e -> assertThat(e.variable()).isEqualTo("LIFESIMULATOR_DB_URL"))
				.hasMessageContaining("LIFESIMULATOR_DB_URL");
	}

	@Test
	void a_url_without_a_user_is_refused_and_the_user_variable_is_named() throws IOException {
		StandardEnvironment env = environment(Map.of("LIFESIMULATOR_DB_URL", "jdbc:postgresql://localhost:5432/example_test"));

		assertThatThrownBy(() -> run(env))
				.isInstanceOfSatisfying(DatabaseNotConfiguredException.class, e -> assertThat(e.variable()).isEqualTo("LIFESIMULATOR_DB_USERNAME"));
	}

	@Test
	void a_user_without_a_url_is_refused() throws IOException {
		StandardEnvironment env = environment(Map.of("LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThatThrownBy(() -> run(env)).isInstanceOf(DatabaseNotConfiguredException.class);
	}

	@Test
	void blank_values_count_as_not_configured() throws IOException {
		StandardEnvironment env = environment(Map.of("LIFESIMULATOR_DB_URL", "   ", "LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThatThrownBy(() -> run(env)).isInstanceOf(DatabaseNotConfiguredException.class);
	}

	@Test
	void only_postgresql_urls_are_accepted() throws IOException {
		StandardEnvironment env = environment(Map.of("LIFESIMULATOR_DB_URL", "jdbc:mysql://localhost/example", "LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThatThrownBy(() -> run(env))
				.isInstanceOf(DatabaseNotConfiguredException.class)
				.hasMessageContaining("jdbc:postgresql:");
	}

	@Test
	void an_explicit_url_and_user_are_accepted() throws IOException {
		StandardEnvironment env = environment(Map.of(
				"LIFESIMULATOR_DB_URL", "jdbc:postgresql://localhost:5432/example_test",
				"LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThatCode(() -> run(env)).doesNotThrowAnyException();
	}

	@Test
	void the_standard_spring_settings_are_accepted_too_because_they_are_just_as_explicit() throws IOException {
		StandardEnvironment env = environment(Map.of(
				"spring.datasource.url", "jdbc:postgresql://localhost:5432/example_test",
				"spring.datasource.username", "someone"));

		assertThatCode(() -> run(env)).doesNotThrowAnyException();
	}

	@Test
	void a_message_never_contains_a_value_the_operator_supplied() throws IOException {
		StandardEnvironment env = environment(Map.of(
				"LIFESIMULATOR_DB_URL", "jdbc:mysql://secret-host/db?user=a&password=hunter2",
				"LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThatThrownBy(() -> run(env))
				.hasMessageNotContaining("hunter2")
				.hasMessageNotContaining("secret-host");
	}

	@Test
	void the_failure_analysis_tells_the_operator_what_to_set_without_a_stack_trace() {
		DatabaseNotConfiguredException cause = new DatabaseNotConfiguredException("LIFESIMULATOR_DB_URL", "no value was supplied");

		FailureAnalysis analysis = new DatabaseNotConfiguredFailureAnalyzer().analyze(cause);

		assertThat(analysis).isNotNull();
		assertThat(analysis.getDescription()).contains("The database is not configured").contains("LIFESIMULATOR_DB_URL").contains("no default database");
		assertThat(analysis.getAction()).contains("LIFESIMULATOR_DB_URL").contains("LIFESIMULATOR_DB_USERNAME").contains("_test");
	}

	@Test
	void the_guard_runs_after_the_test_classpath_has_supplied_its_test_database() {
		assertThat(new TestDatabaseEnvironmentPostProcessor().getOrder())
				.as("the test database settings must be in place before the guard looks")
				.isLessThan(new DatabaseConfigurationGuard().getOrder())
				.isLessThan(Ordered.LOWEST_PRECEDENCE);
	}
}
