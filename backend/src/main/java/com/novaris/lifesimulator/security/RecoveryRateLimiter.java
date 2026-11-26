package com.novaris.lifesimulator.security;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.config.RecoverySecurityProperties;
import com.novaris.lifesimulator.dto.recovery.RecoveryStartResponse;
import com.novaris.lifesimulator.entity.RecoveryRateLimit;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.RecoveryRateLimitRepository;
import com.novaris.lifesimulator.service.AuditLogService;

/**
 * Multi-layer security coordinator for password recovery:
 * 1. Bounded IP-based sliding-window rate limiting with safe concurrent eviction
 * 2. Concurrency-safe persistent rate limiting with PostgreSQL atomic upsert
 * 3. Linearized cooldown check-and-verify authorization decision point
 * 4. Independent HMAC-SHA256 operations for decoy question generation and identifier pseudonymization
 * 5. Safe lifecycle cleanup for expired rate-limit metadata
 */
@Component
public class RecoveryRateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RecoveryRateLimiter.class);
	private static final String HMAC_ALGORITHM = "HmacSHA256";
	private static final int MAX_TRACKED_IPS = 10_000;
	private static final int HARD_CAP_TRACKED_IPS = 10_500;
	private static final long SATURATION_AUDIT_INTERVAL_SECONDS = 10;

	private final RecoveryRateLimitRepository rateLimitRepository;
	private final RecoverySecurityProperties properties;
	private final AuditLogService auditLogService;

	// In-memory bounded window counters per client IP
	private final ConcurrentHashMap<String, IpWindow> ipCounters = new ConcurrentHashMap<>();

	// Dedicated admission lock protecting new-key admission and eviction
	private final Object admissionLock = new Object();

	// Rate-limiting timestamp for capacity-saturation audit logging to prevent DB write amplification
	private final AtomicLong lastSaturationAuditEpochSecond = new AtomicLong(0);

	public RecoveryRateLimiter(RecoveryRateLimitRepository rateLimitRepository,
			RecoverySecurityProperties properties,
			AuditLogService auditLogService) {
		this.rateLimitRepository = rateLimitRepository;
		this.properties = properties;
		this.auditLogService = auditLogService;
	}

	/**
	 * Layer 1: Check and record an incoming recovery request by client remote IP.
	 * Enforces maximum requests per minute window with strictly bounded memory.
	 * Uses lock-free fast-path for tracked IPs and admissionLock for new IP admissions.
	 */
	public void checkAndRecordIp(String ipAddress) {
		if (ipAddress == null || ipAddress.isBlank()) {
			return;
		}

		long currentMinute = Instant.now().getEpochSecond() / 60;

		// Step 1: Lock-free fast path for already tracked IPs
		IpWindow window = ipCounters.get(ipAddress);

		// Step 2: Admission path for untracked IPs under admissionLock
		if (window == null) {
			synchronized (admissionLock) {
				window = ipCounters.get(ipAddress);
				if (window == null) {
					// Prune expired or low-activity entries when capacity threshold is reached
					if (ipCounters.size() >= MAX_TRACKED_IPS) {
						evictStaleOrOneOffEntries(currentMinute);
					}

					// Strict capacity invariant: reject new admissions when map is saturated
					if (ipCounters.size() >= MAX_TRACKED_IPS) {
						log.warn("recovery_ip_rate_limited_saturated ip={}", ipAddress);
						recordSaturationAuditThrottled();
						throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
								"Too many recovery requests. Please wait a moment before trying again.");
					}

					// Hard cap invariant failsafe
					if (ipCounters.size() >= HARD_CAP_TRACKED_IPS) {
						log.warn("recovery_ip_rate_limited_hard_cap ip={}", ipAddress);
						recordSaturationAuditThrottled();
						throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
								"Too many recovery requests. Please wait a moment before trying again.");
					}

					// Safely admit new IP
					window = new IpWindow(currentMinute, new AtomicInteger(1));
					ipCounters.put(ipAddress, window);
					return; // First request is well within limit
				}
			}
		}

		// Step 3: Update existing tracked IP entry
		int count;
		if (window.minuteWindow == currentMinute) {
			count = window.counter.incrementAndGet();
		} else {
			// Minute rolled over: atomically reset window for this IP
			window = ipCounters.compute(ipAddress, (ip, cur) -> {
				if (cur == null || cur.minuteWindow != currentMinute) {
					return new IpWindow(currentMinute, new AtomicInteger(1));
				}
				cur.counter.incrementAndGet();
				return cur;
			});
			count = window.counter.get();
		}

		if (count > properties.getIpRateLimitPerMinute()) {
			log.warn("recovery_ip_rate_limited ip={}", ipAddress);
			// Audit only on the exact threshold crossing (count == limit + 1) to eliminate DB write amplification
			if (count == properties.getIpRateLimitPerMinute() + 1) {
				recordIpRateLimitedAuditSafe();
			}
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
					"Too many recovery requests from this IP address. Please wait a moment before trying again.");
		}
	}

	/**
	 * Layer 3: Check if an account identifier is currently under temporary recovery cooldown.
	 */
	@Transactional(readOnly = true)
	public void checkIdentifierLockout(String normalizedEmail) {
		String identifierHash = hashIdentifier(normalizedEmail);
		Optional<RecoveryRateLimit> recordOpt = rateLimitRepository.findByIdentifierHash(identifierHash);

		recordOpt.ifPresent(record -> {
			Instant lockedUntil = record.getLockedUntil();
			if (lockedUntil != null && lockedUntil.isAfter(Instant.now())) {
				log.warn("recovery_attempt_blocked_locked identifier_hash={}", record.getIdentifierHash());
				recordAuditSafe("PASSWORD_RECOVERY_ATTEMPT_LOCKED");
				throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RECOVERY_LOCKED",
						"Password recovery is temporarily locked due to too many failed attempts. Please try again later.");
			}
		});
	}

	/**
	 * Layer 4 & 5: Atomically record a failed recovery answer attempt with concurrency safety.
	 * Eliminates first-insert race conditions via ensureRecordExists() followed by pessimistic row locking.
	 * Runs in an isolated transaction (REQUIRES_NEW) so failed attempts survive outer transaction rollbacks.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void recordFailedAttempt(String normalizedEmail) {
		String identifierHash = hashIdentifier(normalizedEmail);
		Instant now = Instant.now();

		// Concurrency-safe atomic insert-if-absent to avoid unique constraint race condition
		rateLimitRepository.ensureRecordExists(identifierHash, now);

		RecoveryRateLimit record = rateLimitRepository.findByIdentifierHashForUpdate(identifierHash)
				.orElseGet(() -> new RecoveryRateLimit(identifierHash));

		// Auto-reset attempt counter if previous attempts were outside the rolling attempt window
		if (record.getFailedAttempts() > 0 && record.getLockedUntil() == null) {
			Duration elapsedSinceLast = Duration.between(record.getLastAttemptAt(), now);
			if (elapsedSinceLast.toMinutes() >= properties.getAttemptWindowMinutes()) {
				record.setFailedAttempts(0);
				record.setFirstAttemptAt(now);
			}
		}

		// Reset if previous lock expired
		if (record.getLockedUntil() != null && record.getLockedUntil().isBefore(now)) {
			record.setFailedAttempts(0);
			record.setLockedUntil(null);
			record.setFirstAttemptAt(now);
		}

		record.setFailedAttempts(record.getFailedAttempts() + 1);
		record.setLastAttemptAt(now);

		if (record.getFailedAttempts() >= properties.getMaxFailedAttempts()) {
			Instant lockUntil = now.plus(Duration.ofMinutes(properties.getLockoutDurationMinutes()));
			record.setLockedUntil(lockUntil);
			log.warn("recovery_account_locked identifier_hash={} until={}", identifierHash, lockUntil);
			recordAuditSafe("PASSWORD_RECOVERY_LOCKOUT");
		}

		rateLimitRepository.saveAndFlush(record);
	}

	/**
	 * Layer 4: Linearized cooldown check-and-verify authorization decision point.
	 * Atomically re-validates that no concurrent request committed a cooldown while BCrypt was evaluating.
	 * If no cooldown is active, resets the failed attempts counter and clears lockout under the row lock.
	 * Runs in an isolated transaction (REQUIRES_NEW) to prevent persistence context pollution in the outer flow.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void authorizeRecoverySuccess(String normalizedEmail) {
		String identifierHash = hashIdentifier(normalizedEmail);
		Instant now = Instant.now();

		rateLimitRepository.ensureRecordExists(identifierHash, now);

		RecoveryRateLimit record = rateLimitRepository.findByIdentifierHashForUpdate(identifierHash)
				.orElseGet(() -> new RecoveryRateLimit(identifierHash));

		// Invariant check: if a concurrent thread committed a lockout during answer verification, reject
		if (record.getLockedUntil() != null && record.getLockedUntil().isAfter(now)) {
			log.warn("recovery_authorization_rejected_due_to_concurrent_lockout identifier_hash={}", identifierHash);
			recordAuditSafe("PASSWORD_RECOVERY_ATTEMPT_LOCKED");
			throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RECOVERY_LOCKED",
					"Password recovery is temporarily locked due to too many failed attempts. Please try again later.");
		}

		// Authorization granted: reset failed attempts under the row lock
		record.setFailedAttempts(0);
		record.setLockedUntil(null);
		rateLimitRepository.saveAndFlush(record);
	}

	/**
	 * Backward-compatible alias for successful recovery authorization and attempt reset.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void resetFailedAttempts(String normalizedEmail) {
		authorizeRecoverySuccess(normalizedEmail);
	}

	int getTrackedIpCount() {
		return ipCounters.size();
	}

	void clearTrackedIps() {
		synchronized (admissionLock) {
			ipCounters.clear();
		}
	}

	/**
	 * Generates exactly three deterministic decoy security questions for nonexistent accounts
	 * using HMAC-SHA256 with the independent server-side decoy secret key and domain separation.
	 */
	public List<RecoveryStartResponse.SecurityQuestion> generateDecoyQuestions(String normalizedEmail) {
		byte[] payload = ("decoy-question-v1:" + normalizedEmail).getBytes(StandardCharsets.UTF_8);
		byte[] hmacBytes = computeHmac(payload, properties.getDecoySecret());
		List<String> pool = new ArrayList<>(SecurityQuestionCatalog.getApprovedIds());

		List<RecoveryStartResponse.SecurityQuestion> result = new ArrayList<>(3);
		for (int i = 0; i < 3 && !pool.isEmpty(); i++) {
			int unsignedByte = hmacBytes[i] & 0xFF;
			int index = unsignedByte % pool.size();
			String questionId = pool.remove(index);
			result.add(new RecoveryStartResponse.SecurityQuestion(questionId,
					SecurityQuestionCatalog.getQuestionText(questionId)));
		}
		return result;
	}

	/**
	 * Computes a keyed SHA-256 HMAC of the normalized email for privacy-preserving persistent storage
	 * using the independent identifier secret key and domain separation.
	 */
	public String hashIdentifier(String normalizedEmail) {
		byte[] payload = ("recovery-id-v1:" + normalizedEmail).getBytes(StandardCharsets.UTF_8);
		byte[] hmac = computeHmac(payload, properties.getIdentifierSecret());
		return toHex(hmac);
	}

	/**
	 * Purges expired rate-limit records older than the specified retention duration.
	 * Never deletes records with active cooldowns or within active attempt windows.
	 */
	@Transactional
	public int cleanupExpiredRecords(Duration retentionPeriod) {
		Instant cutoff = Instant.now().minus(retentionPeriod);
		return rateLimitRepository.deleteExpiredRecords(cutoff);
	}

	private byte[] computeHmac(byte[] data, String secret) {
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			SecretKeySpec keySpec = new SecretKeySpec(
					secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
			mac.init(keySpec);
			return mac.doFinal(data);
		} catch (NoSuchAlgorithmException | InvalidKeyException e) {
			throw new IllegalStateException("Failed to calculate HMAC for recovery security", e);
		}
	}

	private String toHex(byte[] bytes) {
		StringBuilder sb = new StringBuilder(bytes.length * 2);
		for (byte b : bytes) {
			sb.append(String.format("%02x", b));
		}
		return sb.toString();
	}

	private void evictStaleOrOneOffEntries(long currentMinute) {
		// Step 1: Remove expired minute windows
		ipCounters.entrySet().removeIf(entry -> entry.getValue().minuteWindow < currentMinute);

		// Step 2: If still exceeding capacity during a single-minute flood,
		// evict one-off entries (counter <= 1) down to 80% capacity.
		// NEVER evict currently rate-limited IPs (counter > limit) during their active minute to prevent bypass.
		if (ipCounters.size() >= MAX_TRACKED_IPS) {
			int targetRemoval = ipCounters.size() - (int) (MAX_TRACKED_IPS * 0.8);
			int removed = 0;

			Iterator<Map.Entry<String, IpWindow>> it = ipCounters.entrySet().iterator();
			while (it.hasNext() && removed < targetRemoval) {
				Map.Entry<String, IpWindow> entry = it.next();
				if (entry.getValue().minuteWindow < currentMinute || entry.getValue().counter.get() <= 1) {
					it.remove();
					removed++;
				}
			}
		}
	}

	private void recordSaturationAuditThrottled() {
		long nowSeconds = Instant.now().getEpochSecond();
		long lastAudit = lastSaturationAuditEpochSecond.get();
		if (nowSeconds - lastAudit >= SATURATION_AUDIT_INTERVAL_SECONDS) {
			if (lastSaturationAuditEpochSecond.compareAndSet(lastAudit, nowSeconds)) {
				recordAuditSafe("RECOVERY_IP_CAPACITY_SATURATED");
			}
		}
	}

	private void recordIpRateLimitedAuditSafe() {
		recordAuditSafe("RECOVERY_IP_RATE_LIMITED");
	}

	private void recordAuditSafe(String eventType) {
		try {
			if (auditLogService != null) {
				auditLogService.createAnonymous(eventType, null);
			}
		} catch (Exception e) {
			log.error("Failed to persist security audit event type={}: {}", eventType, e.getMessage());
		}
	}

	private static final class IpWindow {
		final long minuteWindow;
		final AtomicInteger counter;

		IpWindow(long minuteWindow, AtomicInteger counter) {
			this.minuteWindow = minuteWindow;
			this.counter = counter;
		}
	}
}
