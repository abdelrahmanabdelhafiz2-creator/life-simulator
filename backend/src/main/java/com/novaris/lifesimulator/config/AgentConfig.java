package com.novaris.lifesimulator.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Beans shared by the Agent. The clock is injectable so analyses that depend on "today" are testable. */
@Configuration
public class AgentConfig {

	@Bean
	Clock systemClock() {
		return Clock.systemDefaultZone();
	}
}
