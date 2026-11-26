package com.novaris.lifesimulator.config;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/** Turns {@link DatabaseNotConfiguredException} into the standard "APPLICATION FAILED TO START" block. */
public class DatabaseNotConfiguredFailureAnalyzer extends AbstractFailureAnalyzer<DatabaseNotConfiguredException> {

	@Override
	protected FailureAnalysis analyze(Throwable rootFailure, DatabaseNotConfiguredException cause) {
		return new FailureAnalysis(
				cause.getMessage() + " Life Simulator has no default database, on purpose, so that a forgotten setting"
						+ " can never fall through to real data.",
				"Set LIFESIMULATOR_DB_URL (jdbc:postgresql://host:port/<your_database>) and LIFESIMULATOR_DB_USERNAME"
						+ " (and LIFESIMULATOR_DB_PASSWORD) in the environment of the process, then start again."
						+ " For a throw-away run use a database whose name ends in _test.",
				cause);
	}
}
