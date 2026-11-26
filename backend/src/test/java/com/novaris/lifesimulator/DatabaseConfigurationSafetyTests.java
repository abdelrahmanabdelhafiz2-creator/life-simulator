package com.novaris.lifesimulator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * The application has no default database. These checks open no connection and start no Spring context, so they run
 * anywhere and can never reach a real database.
 *
 * <p>The environment used here contains only {@code application.yaml} plus the variables a test passes in. It
 * deliberately excludes this machine's own system properties and environment variables, so the result does not depend
 * on who runs the test or on what their shell has exported.
 */
class DatabaseConfigurationSafetyTests {

	private static final Pattern PROTECTED_URL =
			Pattern.compile("jdbc:postgresql://[^\\s'\"`]*/life_simulator(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
	private static final Pattern PROTECTED_NAME = Pattern.compile("life_simulator(?![A-Za-z0-9_])", Pattern.CASE_INSENSITIVE);
	private static final Pattern PROTECTED_PARAMETER_DEFAULT =
			Pattern.compile("\\$Database\\s*=\\s*['\"]life_simulator['\"]", Pattern.CASE_INSENSITIVE);

	private static StandardEnvironment environment(Map<String, Object> variables) throws IOException {
		StandardEnvironment env = new StandardEnvironment();
		env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		// application.yaml, parsed the way Spring Boot parses it.
		List<PropertySource<?>> yaml = new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yaml"));
		yaml.forEach(source -> env.getPropertySources().addLast(source));
		if (!variables.isEmpty()) {
			env.getPropertySources().addFirst(new MapPropertySource("variables", variables));
		}
		return env;
	}

	/**
	 * Spring Boot itself binds an unresolved placeholder as the literal text, so the live application is protected by
	 * {@code DatabaseConfigurationGuard} (tested in {@code DatabaseConfigurationGuardTests}). This test pins the
	 * yaml: it must not carry a fallback value that would make the guard's job impossible.
	 */
	@Test
	void without_explicit_configuration_no_database_url_can_be_resolved() throws IOException {
		StandardEnvironment env = environment(Map.of());

		assertThatThrownBy(() -> env.getProperty("spring.datasource.url"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("LIFESIMULATOR_DB_URL");
	}

	@Test
	void without_explicit_configuration_no_database_user_can_be_resolved() throws IOException {
		StandardEnvironment env = environment(Map.of("LIFESIMULATOR_DB_URL", "jdbc:postgresql://localhost:5432/example_test"));

		assertThatThrownBy(() -> env.getProperty("spring.datasource.username"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("LIFESIMULATOR_DB_USERNAME");
	}

	@Test
	void a_user_without_a_url_is_not_enough() throws IOException {
		StandardEnvironment env = environment(Map.of("LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThatThrownBy(() -> env.getProperty("spring.datasource.url")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void explicit_configuration_is_used_exactly_as_given() throws IOException {
		StandardEnvironment env = environment(Map.of(
				"LIFESIMULATOR_DB_URL", "jdbc:postgresql://db.example:6543/example_test",
				"LIFESIMULATOR_DB_USERNAME", "someone"));

		assertThat(env.getProperty("spring.datasource.url")).isEqualTo("jdbc:postgresql://db.example:6543/example_test");
		assertThat(env.getProperty("spring.datasource.username")).isEqualTo("someone");
	}

	@Test
	void only_the_password_may_be_left_empty() throws IOException {
		StandardEnvironment env = environment(Map.of());

		assertThat(env.getProperty("spring.datasource.password")).isEmpty();
	}

	@Test
	void no_runtime_resource_or_source_file_names_the_protected_database() throws IOException {
		List<String> hits = new ArrayList<>();
		for (Path root : List.of(Path.of("src", "main", "resources"), Path.of("src", "main", "java"))) {
			try (Stream<Path> files = Files.walk(root)) {
				for (Path file : files.filter(Files::isRegularFile).toList()) {
					if (PROTECTED_NAME.matcher(Files.readString(file)).find()) {
						hits.add(file.toString());
					}
				}
			}
		}
		assertThat(hits).as("files under src/main that mention the protected database name").isEmpty();
	}

	@Test
	void no_script_or_template_defaults_to_the_protected_database() throws IOException {
		List<String> hits = new ArrayList<>();
		List<Path> files = new ArrayList<>();
		files.add(Path.of("..", ".env.example"));
		try (Stream<Path> scripts = Files.walk(Path.of("..", "scripts"))) {
			scripts.filter(p -> p.toString().endsWith(".ps1")).forEach(files::add);
		}
		for (Path file : files) {
			String text = Files.readString(file);
			if (PROTECTED_URL.matcher(text).find()) {
				hits.add(file.getFileName() + " contains a JDBC URL for the protected database");
			}
			if (PROTECTED_PARAMETER_DEFAULT.matcher(text).find()) {
				hits.add(file.getFileName() + " defaults its -Database parameter to the protected database");
			}
		}
		assertThat(files).as("the scripts and the template were found").hasSizeGreaterThan(4);
		assertThat(hits).isEmpty();
	}
}
