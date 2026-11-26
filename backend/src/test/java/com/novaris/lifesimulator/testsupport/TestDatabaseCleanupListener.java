package com.novaris.lifesimulator.testsupport;

import javax.sql.DataSource;

import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * Spring {@link TestExecutionListener} that cleans test data before and after each test class.
 *
 * <p>Handles:
 * <ul>
 *   <li>Pre-test cleanup: removes leftover data from previous failed or interrupted test runs.</li>
 *   <li>Post-test cleanup: cleans data after successful or failed test runs.</li>
 * </ul>
 */
public class TestDatabaseCleanupListener implements TestExecutionListener, Ordered {

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;
	}

	@Override
	public void beforeTestClass(TestContext testContext) {
		cleanIfApplicable(testContext);
	}

	@Override
	public void afterTestClass(TestContext testContext) {
		cleanIfApplicable(testContext);
	}

	private void cleanIfApplicable(TestContext testContext) {
		if (testContext.hasApplicationContext()) {
			ApplicationContext applicationContext = testContext.getApplicationContext();
			if (applicationContext.containsBean("dataSource")) {
				try {
					DataSource dataSource = applicationContext.getBean(DataSource.class);
					TestDatabaseCleaner.clean(dataSource);
				}
				catch (Exception e) {
					if (e instanceof IllegalStateException && e.getMessage() != null
							&& e.getMessage().contains("REFUSING TO RUN TESTS")) {
						throw (IllegalStateException) e;
					}
					throw new IllegalStateException("Test database cleanup failed: " + e.getMessage(), e);
				}
			}
		}
	}
}
