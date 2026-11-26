package com.novaris.lifesimulator.config;

import java.security.SecureRandom;
import java.util.Base64;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Configuration properties for password recovery security:
 * - Brute-force attempt limits and temporary cooldown
 * - IP-based rate limiting
 * - Independent cryptographic HMAC keys for decoy questions and identifier hashing
 * - Environment-aware startup validation (fail-fast in production, ephemeral random in dev/test)
 */
@Component
@ConfigurationProperties(prefix = "lifesimulator.security.recovery")
public class RecoverySecurityProperties implements InitializingBean {

	private static final Logger log = LoggerFactory.getLogger(RecoverySecurityProperties.class);
	private static final String STATIC_FALLBACK = "lifesimulator-recovery-decoy-fallback-secret-2026";
	private static final int MIN_KEY_LENGTH = 32;

	@Autowired(required = false)
	private Environment environment;

	private int maxFailedAttempts = 5;
	private int lockoutDurationMinutes = 15;
	private int attemptWindowMinutes = 30;
	private int ipRateLimitPerMinute = 30;
	private String decoySecret;
	private String identifierSecret;
	private int cleanupRetentionDays = 7;
	private String cleanupCron = "0 0 3 * * *";

	public RecoverySecurityProperties() {
	}

	public RecoverySecurityProperties(Environment environment) {
		this.environment = environment;
	}

	@Override
	public void afterPropertiesSet() {
		boolean isProduction = false;
		if (environment != null) {
			isProduction = environment.acceptsProfiles(Profiles.of("prod", "production"))
					|| "true".equalsIgnoreCase(environment.getProperty("lifesimulator.production"));
		}

		if (isProduction) {
			// Production MUST fail fast if either secret is missing, default, or weak
			if (decoySecret == null || decoySecret.isBlank() || STATIC_FALLBACK.equals(decoySecret)
					|| decoySecret.length() < MIN_KEY_LENGTH) {
				throw new IllegalStateException(
						"Production startup aborted: LIFESIMULATOR_RECOVERY_DECOY_SECRET must be explicitly configured with at least "
								+ MIN_KEY_LENGTH + " characters.");
			}
			if (identifierSecret == null || identifierSecret.isBlank() || STATIC_FALLBACK.equals(identifierSecret)
					|| identifierSecret.length() < MIN_KEY_LENGTH) {
				throw new IllegalStateException(
						"Production startup aborted: LIFESIMULATOR_RECOVERY_IDENTIFIER_SECRET must be explicitly configured with at least "
								+ MIN_KEY_LENGTH + " characters.");
			}
			if (decoySecret.equals(identifierSecret)) {
				throw new IllegalStateException(
						"Production startup aborted: LIFESIMULATOR_RECOVERY_DECOY_SECRET and LIFESIMULATOR_RECOVERY_IDENTIFIER_SECRET must be distinct independent keys.");
			}
		} else {
			// Development / Test: generate strong ephemeral random keys in memory if unconfigured
			if (decoySecret == null || decoySecret.isBlank() || STATIC_FALLBACK.equals(decoySecret)) {
				byte[] randomBytes = new byte[MIN_KEY_LENGTH];
				new SecureRandom().nextBytes(randomBytes);
				this.decoySecret = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
				log.info("Initialized ephemeral in-memory decoy secret for development/test environment.");
			}
			if (identifierSecret == null || identifierSecret.isBlank() || STATIC_FALLBACK.equals(identifierSecret)) {
				byte[] randomBytes = new byte[MIN_KEY_LENGTH];
				new SecureRandom().nextBytes(randomBytes);
				this.identifierSecret = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
				log.info("Initialized ephemeral in-memory identifier secret for development/test environment.");
			}
		}

		// Validate numeric thresholds
		if (maxFailedAttempts <= 0) {
			throw new IllegalStateException("maxFailedAttempts must be greater than 0");
		}
		if (lockoutDurationMinutes <= 0) {
			throw new IllegalStateException("lockoutDurationMinutes must be greater than 0");
		}
		if (attemptWindowMinutes <= 0) {
			throw new IllegalStateException("attemptWindowMinutes must be greater than 0");
		}
		if (ipRateLimitPerMinute <= 0) {
			throw new IllegalStateException("ipRateLimitPerMinute must be greater than 0");
		}
		if (cleanupRetentionDays <= 0) {
			throw new IllegalStateException("cleanupRetentionDays must be greater than 0");
		}
	}

	public int getMaxFailedAttempts() {
		return maxFailedAttempts;
	}

	public void setMaxFailedAttempts(int maxFailedAttempts) {
		this.maxFailedAttempts = maxFailedAttempts;
	}

	public int getLockoutDurationMinutes() {
		return lockoutDurationMinutes;
	}

	public void setLockoutDurationMinutes(int lockoutDurationMinutes) {
		this.lockoutDurationMinutes = lockoutDurationMinutes;
	}

	public int getAttemptWindowMinutes() {
		return attemptWindowMinutes;
	}

	public void setAttemptWindowMinutes(int attemptWindowMinutes) {
		this.attemptWindowMinutes = attemptWindowMinutes;
	}

	public int getIpRateLimitPerMinute() {
		return ipRateLimitPerMinute;
	}

	public void setIpRateLimitPerMinute(int ipRateLimitPerMinute) {
		this.ipRateLimitPerMinute = ipRateLimitPerMinute;
	}

	public String getDecoySecret() {
		return decoySecret;
	}

	public void setDecoySecret(String decoySecret) {
		this.decoySecret = decoySecret;
	}

	public String getIdentifierSecret() {
		return identifierSecret;
	}

	public void setIdentifierSecret(String identifierSecret) {
		this.identifierSecret = identifierSecret;
	}

	public int getCleanupRetentionDays() {
		return cleanupRetentionDays;
	}

	public void setCleanupRetentionDays(int cleanupRetentionDays) {
		this.cleanupRetentionDays = cleanupRetentionDays;
	}

	public String getCleanupCron() {
		return cleanupCron;
	}

	public void setCleanupCron(String cleanupCron) {
		this.cleanupCron = cleanupCron;
	}
}
