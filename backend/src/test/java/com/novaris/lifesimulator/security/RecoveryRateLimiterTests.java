package com.novaris.lifesimulator.security;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.novaris.lifesimulator.config.RecoverySecurityProperties;
import com.novaris.lifesimulator.entity.RecoveryRateLimit;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.RecoveryRateLimitRepository;
import com.novaris.lifesimulator.service.AuditLogService;

class RecoveryRateLimiterTests {

	private RecoveryRateLimitRepository repository;
	private RecoverySecurityProperties properties;
	private AuditLogService auditLogService;
	private RecoveryRateLimiter limiter;

	@BeforeEach
	void setUp() {
		repository = mock(RecoveryRateLimitRepository.class);
		properties = new RecoverySecurityProperties();
		properties.setDecoySecret("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
		properties.setIdentifierSecret("fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210");
		properties.setIpRateLimitPerMinute(5);
		properties.afterPropertiesSet();

		auditLogService = mock(AuditLogService.class);
		limiter = new RecoveryRateLimiter(repository, properties, auditLogService);
	}

	@Test
	void checkAndRecordIpAllowsRequestsUpToLimitAndBlocksSubsequent() {
		String ip = "192.168.1.100";
		for (int i = 0; i < 5; i++) {
			assertDoesNotThrow(() -> limiter.checkAndRecordIp(ip));
		}

		ApiException ex = assertThrows(ApiException.class, () -> limiter.checkAndRecordIp(ip));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
		assertEquals("RATE_LIMITED", ex.getCode());
	}

	@Test
	void checkAndRecordIpEvictsOneOffEntriesUnderCapacityPressure() {
		// Populate with 10,000 single-request IPs
		for (int i = 0; i < 10_000; i++) {
			limiter.checkAndRecordIp("10.0." + (i / 256) + "." + (i % 256));
		}
		assertEquals(10_000, limiter.getTrackedIpCount());

		// 10,001st IP triggers eviction of one-off entries down to 80% (8,000)
		assertDoesNotThrow(() -> limiter.checkAndRecordIp("172.16.0.1"));
		assertTrue(limiter.getTrackedIpCount() <= 8_002);
	}

	@Test
	void checkAndRecordIpHardMemoryBoundEnforcedUnderMultiRequestFlood() {
		// Populate up to MAX_TRACKED_IPS (10,000) with 2 requests each so they cannot be evicted as one-offs
		for (int i = 0; i < 10_000; i++) {
			String ip = "10.0." + (i / 256) + "." + (i % 256);
			limiter.checkAndRecordIp(ip);
			limiter.checkAndRecordIp(ip);
		}

		assertEquals(10_000, limiter.getTrackedIpCount());

		// When all tracked entries have counter >= 2, eviction cannot prune them.
		// The 10,001st untracked IP must be rejected due to memory saturation.
		ApiException ex = assertThrows(ApiException.class, () -> limiter.checkAndRecordIp("172.16.0.1"));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
		assertEquals("RATE_LIMITED", ex.getCode());

		// Tracked count must remain bounded at exactly 10,000 (and well within 10,500 hard cap)
		assertEquals(10_000, limiter.getTrackedIpCount());
	}

	@Test
	void checkAndRecordIpConcurrentFloodEnforcesStrictGlobalCapacityLimit() throws InterruptedException, ExecutionException {
		// Stress test concurrent admission of 12,000 distinct IP addresses across 32 threads
		int threadCount = 32;
		int totalIps = 12_000;
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		CountDownLatch startLatch = new CountDownLatch(1);
		List<Future<Boolean>> futures = new ArrayList<>();
		AtomicInteger rateLimitedCount = new AtomicInteger(0);
		AtomicInteger admittedCount = new AtomicInteger(0);

		for (int i = 0; i < totalIps; i++) {
			final String ip = "10." + ((i / 65536) % 256) + "." + ((i / 256) % 256) + "." + (i % 256);
			futures.add(executor.submit(() -> {
				startLatch.await();
				try {
					limiter.checkAndRecordIp(ip);
					// Send a second request so counter becomes 2, preventing one-off eviction
					limiter.checkAndRecordIp(ip);
					admittedCount.incrementAndGet();
					return true;
				} catch (ApiException e) {
					if (e.getStatus() == HttpStatus.TOO_MANY_REQUESTS && "RATE_LIMITED".equals(e.getCode())) {
						rateLimitedCount.incrementAndGet();
						return false;
					}
					throw e;
				}
			}));
		}

		startLatch.countDown();
		for (Future<Boolean> f : futures) {
			f.get();
		}
		executor.shutdown();
		assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));

		// Invariant 1: Tracked count can NEVER exceed MAX_TRACKED_IPS (10,000) or HARD_CAP_TRACKED_IPS (10,500)
		int trackedCount = limiter.getTrackedIpCount();
		assertTrue(trackedCount <= 10_000, "Tracked IPs must be <= 10,000, but was: " + trackedCount);
		assertTrue(trackedCount <= 10_500, "Tracked IPs must be <= 10,500, but was: " + trackedCount);

		// Invariant 2: Exactly 10,000 IPs admitted, remainder rejected
		assertEquals(10_000, trackedCount);
		assertEquals(10_000, admittedCount.get());
		assertEquals(2_000, rateLimitedCount.get());

		// Invariant 3: Existing tracked IPs can STILL be processed at capacity
		assertDoesNotThrow(() -> limiter.checkAndRecordIp("10.0.0.0"));

		// Invariant 4: Any new untracked IP is immediately rejected
		ApiException satEx = assertThrows(ApiException.class, () -> limiter.checkAndRecordIp("192.168.254.254"));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, satEx.getStatus());
		assertEquals("RATE_LIMITED", satEx.getCode());
	}

	@Test
	void auditLoggingIsThrottledToPreventWriteAmplification() {
		String ip = "192.168.1.50";
		// Limit is 5
		for (int i = 0; i < 5; i++) {
			limiter.checkAndRecordIp(ip);
		}

		// Requests 6 through 50 (45 rejections)
		for (int i = 0; i < 45; i++) {
			assertThrows(ApiException.class, () -> limiter.checkAndRecordIp(ip));
		}

		// Audit should be emitted exactly ONCE for this IP (on crossing limit: count == 6)
		verify(auditLogService, times(1))
				.createAnonymous(eq("RECOVERY_IP_RATE_LIMITED"), isNull());
	}

	@Test
	void capacitySaturationAuditIsThrottledUnderFlood() {
		// Fill map to capacity with counter >= 2
		for (int i = 0; i < 10_000; i++) {
			String ip = "10.0." + (i / 256) + "." + (i % 256);
			limiter.checkAndRecordIp(ip);
			limiter.checkAndRecordIp(ip);
		}

		// Flood with 100 rejected untracked IPs within 1 second
		for (int i = 0; i < 100; i++) {
			final String untrackedIp = "172.20." + (i / 256) + "." + (i % 256);
			assertThrows(ApiException.class, () -> limiter.checkAndRecordIp(untrackedIp));
		}

		// Saturation audit should be called exactly ONCE due to 10s throttling
		verify(auditLogService, times(1))
				.createAnonymous(eq("RECOVERY_IP_CAPACITY_SATURATED"), isNull());
	}

	@Test
	void auditLoggingFailureDoesNotCrashRateLimitDecision() {
		String ip = "192.168.1.99";
		// Force auditLogService to throw when called
		when(auditLogService.createAnonymous(anyString(), any()))
				.thenThrow(new RuntimeException("Database connection timeout"));

		for (int i = 0; i < 5; i++) {
			limiter.checkAndRecordIp(ip);
		}

		// 6th request triggers rate-limit and audit emission (which fails)
		// Rate limiter must NOT crash with 500, but throw ApiException 429
		ApiException ex = assertThrows(ApiException.class, () -> limiter.checkAndRecordIp(ip));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
		assertEquals("RATE_LIMITED", ex.getCode());
	}

	@Test
	void generateDecoyQuestionsReturnsDeterministicQuestions() {
		var q1 = limiter.generateDecoyQuestions("attacker@example.com");
		var q2 = limiter.generateDecoyQuestions("attacker@example.com");

		assertEquals(3, q1.size());
		assertEquals(3, q2.size());
		assertEquals(q1.get(0).id(), q2.get(0).id());
		assertEquals(q1.get(1).id(), q2.get(1).id());
		assertEquals(q1.get(2).id(), q2.get(2).id());

		// Ensure questions are distinct
		long distinctCount = q1.stream().map(q -> q.id()).distinct().count();
		assertEquals(3, distinctCount);
	}

	@Test
	void hashIdentifierIsDeterministicAndHexEncoded() {
		String h1 = limiter.hashIdentifier("user@example.com");
		String h2 = limiter.hashIdentifier("user@example.com");

		assertNotNull(h1);
		assertEquals(64, h1.length());
		assertEquals(h1, h2);

		// Different email yields different hash
		String h3 = limiter.hashIdentifier("other@example.com");
		assertNotNull(h3);
		assertEquals(64, h3.length());
		assertTrue(!h1.equals(h3));
	}

	@Test
	void checkIdentifierLockoutBlocksWhenLockedUntilIsInFuture() {
		String email = "victim@example.com";
		String hash = limiter.hashIdentifier(email);

		RecoveryRateLimit record = new RecoveryRateLimit(hash);
		record.setLockedUntil(Instant.now().plusSeconds(600));

		when(repository.findByIdentifierHash(hash)).thenReturn(Optional.of(record));

		ApiException ex = assertThrows(ApiException.class, () -> limiter.checkIdentifierLockout(email));
		assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
		assertEquals("RECOVERY_LOCKED", ex.getCode());
	}

	@Test
	void checkIdentifierLockoutConsultsOnlyTheKeyedIdentifierHash() {
		String email = "nobody@example.com";

		assertDoesNotThrow(() -> limiter.checkIdentifierLockout(email));

		verify(repository, times(1)).findByIdentifierHash(anyString());
		verify(repository).findByIdentifierHash(limiter.hashIdentifier(email));
	}

	@Test
	void authorizeRecoverySuccessResetsOnlyTheKeyedIdentifierRecord() {
		String email = "owner@example.com";
		String hash = limiter.hashIdentifier(email);
		RecoveryRateLimit record = new RecoveryRateLimit(hash);
		record.setFailedAttempts(3);
		when(repository.findByIdentifierHashForUpdate(hash)).thenReturn(Optional.of(record));

		limiter.authorizeRecoverySuccess(email);

		assertEquals(0, record.getFailedAttempts());
		assertNull(record.getLockedUntil());
		verify(repository, times(1)).findByIdentifierHashForUpdate(anyString());
		verify(repository, times(1)).saveAndFlush(any(RecoveryRateLimit.class));
	}

	@Test
	void hashIdentifierMatchesIndependentHmacSha256Computation() throws Exception {
		// Pins the persisted identifier-hash format (domain prefix + keyed HMAC-SHA256, lowercase hex),
		// so previously stored keyed hashes keep resolving after the legacy-secret cleanup.
		String email = "user@example.com";
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(
				"fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210".getBytes(StandardCharsets.UTF_8),
				"HmacSHA256"));
		byte[] expected = mac.doFinal(("recovery-id-v1:" + email).getBytes(StandardCharsets.UTF_8));

		assertEquals(HexFormat.of().formatHex(expected), limiter.hashIdentifier(email));
	}
}
