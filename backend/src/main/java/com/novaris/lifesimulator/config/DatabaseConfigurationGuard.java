package com.novaris.lifesimulator.config;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Refuses to start the application unless the database has been named explicitly.
 *
 * <p>There is deliberately no default database. A default would sooner or later point a development run, or a
 * test, at real data. This check runs while the environment is prepared, before any bean exists, so no connection
 * pool is created and nothing is opened. {@code application.yaml} reads the values from
 * {@code LIFESIMULATOR_DB_URL} and {@code LIFESIMULATOR_DB_USERNAME}; {@code SPRING_DATASOURCE_URL} and the
 * other standard Spring settings are accepted too, because they are just as explicit.
 *
 * <p>Why a check at all, when the yaml has no fallback: Spring Boot binds an unresolved {@code ${...}} placeholder
 * as the literal text, so without this class a missing variable ends in a long Hibernate stack trace that never
 * mentions the variable. Tests are not affected: the test classpath supplies an explicit {@code *_test} database
 * first (see {@code TestDatabaseEnvironmentPostProcessor}).
 *
 * <p>Only the setting names appear in messages; values (URL query strings can carry a password) never do.
 */
public class DatabaseConfigurationGuard implements EnvironmentPostProcessor, Ordered {

	static final String URL_PROPERTY = "spring.datasource.url";
	static final String USERNAME_PROPERTY = "spring.datasource.username";
	static final String URL_VARIABLE = "LIFESIMULATOR_DB_URL";
	static final String USERNAME_VARIABLE = "LIFESIMULATOR_DB_USERNAME";

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		String url = read(environment, URL_PROPERTY, URL_VARIABLE);
		if (!url.startsWith("jdbc:postgresql:")) {
			throw new DatabaseNotConfiguredException(URL_VARIABLE, "the URL must start with jdbc:postgresql:");
		}
		read(environment, USERNAME_PROPERTY, USERNAME_VARIABLE);
	}

	/** Runs after configuration files and the test-classpath database settings have been added. */
	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}

	private static String read(ConfigurableEnvironment environment, String property, String variable) {
		String value;
		try {
			value = environment.getProperty(property);
		}
		catch (IllegalArgumentException unresolvedPlaceholder) {
			// "${LIFESIMULATOR_DB_URL}" with no variable behind it. Do not echo the exception: it quotes the text.
			value = null;
		}
		if (value == null || value.isBlank()) {
			throw new DatabaseNotConfiguredException(variable, "no value was supplied");
		}
		return value.trim();
	}
}
