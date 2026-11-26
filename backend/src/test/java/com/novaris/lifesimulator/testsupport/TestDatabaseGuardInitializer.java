package com.novaris.lifesimulator.testsupport;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Last line of defence, run before any bean (and therefore before Hibernate or any repository) exists.
 *
 * <p>It re-reads the <em>final</em> datasource settings, so an override introduced later (for example by a test
 * annotation or a command-line argument) is also caught, and it asks the database server which database the
 * session is attached to. A mismatch aborts context start-up and no application SQL runs.
 *
 * <p>In addition, it performs pre-test cleanup of any leftover data from interrupted or failed runs, and registers
 * a JVM shutdown hook for post-test cleanup.
 */
public class TestDatabaseGuardInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {

	@Override
	public void initialize(ConfigurableApplicationContext context) {
		ConfigurableEnvironment environment = context.getEnvironment();
		String url = environment.getProperty("spring.datasource.url");
		String username = environment.getProperty("spring.datasource.username", "postgres");
		String password = environment.getProperty("spring.datasource.password", "");
		TestDatabaseGuard.verifyConnectedDatabase(url, username, password);

		// Pre-test cleanup: ensure any leftover data from prior crashes or test runs is wiped
		TestDatabaseCleaner.clean(url, username, password);

		// Register JVM shutdown hook for post-test cleanup when the test JVM process terminates
		TestDatabaseCleaner.registerShutdownHook(url, username, password);
	}
}
