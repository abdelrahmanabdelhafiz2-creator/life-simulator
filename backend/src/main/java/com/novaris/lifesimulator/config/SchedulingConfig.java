package com.novaris.lifesimulator.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Configuration enabling Spring task scheduling for background maintenance operations.
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
