package com.novaris.lifesimulator.security;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.config.RecoverySecurityProperties;

/**
 * Lightweight scheduled background component to safely purge expired recovery rate-limit metadata.
 * Periodically invokes RecoveryRateLimiter.cleanupExpiredRecords() using the configured retention duration.
 * Keeps cleanup idempotent, safe under multi-instance deployments, and isolates failures from terminating scheduling.
 */
@Component
public class RecoveryRateLimitCleanupScheduler {

	private static final Logger log = LoggerFactory.getLogger(RecoveryRateLimitCleanupScheduler.class);

	private final RecoveryRateLimiter rateLimiter;
	private final RecoverySecurityProperties properties;

	public RecoveryRateLimitCleanupScheduler(RecoveryRateLimiter rateLimiter,
			RecoverySecurityProperties properties) {
		this.rateLimiter = rateLimiter;
		this.properties = properties;
	}

	@Scheduled(cron = "${lifesimulator.security.recovery.cleanup-cron:0 0 3 * * *}")
	public void purgeExpiredRateLimits() {
		try {
			Duration retention = Duration.ofDays(properties.getCleanupRetentionDays());
			int deleted = rateLimiter.cleanupExpiredRecords(retention);
			if (deleted > 0) {
				log.info("purged_expired_recovery_rate_limits count={} retention_days={}",
						deleted, properties.getCleanupRetentionDays());
			} else {
				log.debug("no_expired_recovery_rate_limits_to_purge retention_days={}",
						properties.getCleanupRetentionDays());
			}
		} catch (Exception e) {
			log.error("failed_to_purge_expired_recovery_rate_limits error={}", e.getMessage(), e);
		}
	}
}
