package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/** The per-account budget of AI requests. Pure: a controllable clock, no Spring. */
class AiUsageLimiterTests {

	/** A clock the test moves by hand. */
	private static final class Manual extends Clock {
		long now = 1_000_000;
		@Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
		@Override public Clock withZone(java.time.ZoneId zone) { return this; }
		@Override public Instant instant() { return Instant.ofEpochMilli(now); }
		@Override public long millis() { return now; }
	}

	private static AiUsageLimiter limiter(Manual clock, int perMinute) {
		AiProperties properties = new AiProperties();
		properties.setMaxCallsPerMinute(perMinute);
		return new AiUsageLimiter(properties, clock);
	}

	@Test
	void the_requests_up_to_the_limit_pass_and_the_next_one_is_refused_without_reaching_any_provider() {
		Manual clock = new Manual();
		AiUsageLimiter limiter = limiter(clock, 3);
		UUID user = UUID.randomUUID();
		for (int i = 0; i < 3; i++) {
			assertDoesNotThrow(() -> limiter.acquire(user));
		}
		LlmException refused = assertThrows(LlmException.class, () -> limiter.acquire(user));
		assertEquals(Failure.LOCAL_LIMIT, refused.failure());
		assertTrue(refused.getMessage().contains("3 AI requests"), refused.getMessage());
		assertTrue(refused.getMessage().contains("unaffected"), "the message says that saved data and calculations are not affected");
		assertEquals(false, refused.isAvailabilityFailure(), "a local limit is never a reason to fall back to another provider");
	}

	@Test
	void the_window_slides_so_the_budget_comes_back_after_a_minute() {
		Manual clock = new Manual();
		AiUsageLimiter limiter = limiter(clock, 2);
		UUID user = UUID.randomUUID();
		limiter.acquire(user);
		clock.now += 30_000;
		limiter.acquire(user);
		assertThrows(LlmException.class, () -> limiter.acquire(user));
		clock.now += 29_999; // the first request is 59.999 s old: still counted
		assertThrows(LlmException.class, () -> limiter.acquire(user));
		clock.now += 1; // exactly a minute: it leaves the window, the second one is still inside
		assertDoesNotThrow(() -> limiter.acquire(user));
		assertThrows(LlmException.class, () -> limiter.acquire(user));
	}

	@Test
	void each_account_has_its_own_budget() {
		Manual clock = new Manual();
		AiUsageLimiter limiter = limiter(clock, 1);
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		limiter.acquire(a);
		assertThrows(LlmException.class, () -> limiter.acquire(a));
		assertDoesNotThrow(() -> limiter.acquire(b));
	}

	@Test
	void a_settings_screen_gets_a_429_with_a_stable_code() {
		Manual clock = new Manual();
		AiUsageLimiter limiter = limiter(clock, 1);
		UUID user = UUID.randomUUID();
		limiter.acquireForRequest(user);
		ApiException e = assertThrows(ApiException.class, () -> limiter.acquireForRequest(user));
		assertEquals("AI_USAGE_LIMIT", e.getCode());
		assertEquals(429, e.getStatus().value());
	}

	@Test
	void concurrent_requests_never_exceed_the_budget() throws Exception {
		Manual clock = new Manual();
		AiUsageLimiter limiter = limiter(clock, 10);
		UUID user = UUID.randomUUID();
		java.util.concurrent.atomic.AtomicInteger passed = new java.util.concurrent.atomic.AtomicInteger();
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(8);
		try {
			java.util.List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
			for (int i = 0; i < 100; i++) {
				futures.add(pool.submit(() -> {
					try {
						limiter.acquire(user);
						passed.incrementAndGet();
					}
					catch (LlmException ignored) {
						// refused: expected for most of them
					}
				}));
			}
			for (java.util.concurrent.Future<?> f : futures) {
				f.get(10, java.util.concurrent.TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertEquals(10, passed.get());
	}

	@Test
	void the_configured_limit_is_kept_within_sane_bounds() {
		AiProperties p = new AiProperties();
		p.setMaxCallsPerMinute(0);
		assertEquals(1, p.getMaxCallsPerMinute());
		p.setMaxCallsPerMinute(1_000_000);
		assertEquals(10_000, p.getMaxCallsPerMinute());
		assertEquals(30, new AiProperties().getMaxCallsPerMinute());
	}
}
