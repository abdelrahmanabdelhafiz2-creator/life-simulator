package com.novaris.lifesimulator.testsupport;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Points every Spring test at the test database and nothing else.
 *
 * <p>It deliberately ignores {@code LIFESIMULATOR_DB_URL} (the application's own setting, which an operator may
 * point at any database, including real data). The test datasource comes from {@code LIFESIMULATOR_TEST_DB_URL}
 * and defaults to {@code jdbc:postgresql://localhost:5432/life_simulator_test}. Credentials fall back to the
 * normal {@code LIFESIMULATOR_DB_USERNAME} / {@code LIFESIMULATOR_DB_PASSWORD} because they identify a server
 * user, not a database. Registered through {@code META-INF/spring.factories} on the test classpath only.
 */
public class TestDatabaseEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

	static final String SOURCE_NAME = "lifesimulatorTestDatabase";

	/**
	 * Must run before the production {@code DatabaseConfigurationGuard} (which runs last), so that the guard finds the
	 * explicit test database instead of an unconfigured application.
	 */
	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE - 100;
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		String url = firstNonBlank(System.getenv("LIFESIMULATOR_TEST_DB_URL"), TestDatabaseGuard.DEFAULT_TEST_URL);
		TestDatabaseGuard.requireTestDatabaseUrl(url);

		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("spring.datasource.url", url);
		properties.put("spring.datasource.username", firstNonBlank(System.getenv("LIFESIMULATOR_TEST_DB_USERNAME"),
				System.getenv("LIFESIMULATOR_DB_USERNAME"), "postgres"));
		properties.put("spring.datasource.password", firstNonBlank(System.getenv("LIFESIMULATOR_TEST_DB_PASSWORD"),
				System.getenv("LIFESIMULATOR_DB_PASSWORD"), ""));
		environment.getPropertySources().addFirst(new MapPropertySource(SOURCE_NAME, properties));
	}

	private static String firstNonBlank(String... values) {
		for (String value : values) {
			if (value != null && !value.isBlank()) {
				return value;
			}
		}
		return "";
	}
}
