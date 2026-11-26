package com.novaris.lifesimulator.service.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Validates and reports the effective system AI configuration once the application is up, so a missing key, a router
 * model id or an unreadable stored key is visible in the log at start-up and not only on the first request. It never
 * fails the start (the application is fully usable without a provider) and never prints a secret.
 */
@Component
class AiStartupReporter {

	private static final Logger log = LoggerFactory.getLogger(AiStartupReporter.class);

	private final AiSettingsService settings;

	AiStartupReporter(AiSettingsService settings) {
		this.settings = settings;
	}

	@EventListener(ApplicationReadyEvent.class)
	void report() {
		try {
			String summary = settings.systemSummaryForLog();
			if (summary.contains("usable=true")) {
				log.info("ai_system_provider {}", summary);
			}
			else {
				log.warn("ai_system_provider {}", summary);
			}
		}
		catch (RuntimeException e) {
			log.warn("ai_system_provider could not be checked: {}", e.getClass().getSimpleName());
		}
	}
}
