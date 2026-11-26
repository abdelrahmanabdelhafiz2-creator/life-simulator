package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.PlatformAiGuard.Permit;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

/**
 * The protection of the one shared free-tier OpenRouter key: how many requests may be in flight, how many per minute and
 * per day for every account together, and the pause after the provider itself said "stop". Pure unit tests with a clock
 * the test moves; no network and no sleeping.
 */
class PlatformAiGuardTests {

	/** A clock that only moves when the test says so. */
	private static final class TestClock extends Clock {
		private long now = Instant.parse("2026-11-20T12:00:00Z").toEpochMilli();

		void advance(Duration d) {
			now += d.toMillis();
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return Instant.ofEpochMilli(now);
		}

		@Override
		public long millis() {
			return now;
		}
	}

	private TestClock clock;
	private AiProperties properties;
	private ProviderConfig shared;

	private static ProviderConfig config(Source source, ProviderType type) {
		return new ProviderConfig(source, type, type == ProviderType.GEMINI ? Protocol.GEMINI_GENERATE_CONTENT : Protocol.OPENAI_CHAT_COMPLETIONS,
				"http://127.0.0.1:9/v1", "k", "m", Duration.ofSeconds(5));
	}

	@BeforeEach
	void setUp() {
		clock = new TestClock();
		properties = new AiProperties();
		properties.setPlatformMaxConcurrent(2);
		properties.setPlatformMaxCallsPerMinute(15);
		properties.setPlatformMaxCallsPerDay(0);
		properties.setPlatformWaitSeconds(0);
		shared = config(Source.SYSTEM, ProviderType.OPENROUTER);
	}

	private PlatformAiGuard guard() {
		return new PlatformAiGuard(properties, clock);
	}

	private static LlmException refused(Runnable action) {
		LlmException e = assertThrows(LlmException.class, action::run);
		assertEquals(Failure.PLATFORM_LIMIT, e.failure());
		return e;
	}

	/* ---------- who is guarded ---------- */

	@Test
	void only_the_shared_openrouter_provider_is_guarded() {
		assertTrue(PlatformAiGuard.guards(shared));
		assertEquals(false, PlatformAiGuard.guards(config(Source.PERSONAL, ProviderType.OPENROUTER)), "a person's own OpenRouter key has its own quota");
		assertEquals(false, PlatformAiGuard.guards(config(Source.SYSTEM, ProviderType.GEMINI)));
		assertEquals(false, PlatformAiGuard.guards(config(Source.SYSTEM, ProviderType.LM_STUDIO)));
		assertEquals(false, PlatformAiGuard.guards(null));
	}

	@Test
	void other_providers_are_never_counted_or_paused() {
		properties.setPlatformMaxCallsPerMinute(1);
		PlatformAiGuard guard = guard();
		ProviderConfig personal = config(Source.PERSONAL, ProviderType.OPENROUTER);

		for (int i = 0; i < 50; i++) {
			assertDoesNotThrow(() -> guard.acquire(personal).close());
		}
		guard.onProviderLimit(personal, new LlmException(Failure.QUOTA, 429, "used up", 600_000L));

		assertEquals(0, guard.pausedSeconds());
		assertDoesNotThrow(() -> guard.acquire(personal).close());
	}

	/* ---------- budgets ---------- */

	@Test
	void the_per_minute_budget_is_shared_by_everyone_and_refills_after_a_minute() {
		properties.setPlatformMaxCallsPerMinute(3);
		PlatformAiGuard guard = guard();
		for (int i = 0; i < 3; i++) {
			guard.acquire(shared).close();
		}

		LlmException e = refused(() -> guard.acquire(shared));
		assertTrue(e.getMessage().contains("per minute"), e.getMessage());
		assertTrue(e.getMessage().contains("unaffected"), "the person is told their data and calculations are fine: " + e.getMessage());

		clock.advance(Duration.ofSeconds(59));
		refused(() -> guard.acquire(shared));
		clock.advance(Duration.ofSeconds(2));
		assertDoesNotThrow(() -> guard.acquire(shared).close());
	}

	@Test
	void the_daily_budget_is_optional_and_resets_at_midnight_utc() {
		properties.setPlatformMaxCallsPerMinute(1000);
		properties.setPlatformMaxCallsPerDay(2);
		PlatformAiGuard guard = guard();
		guard.acquire(shared).close();
		guard.acquire(shared).close();

		LlmException e = refused(() -> guard.acquire(shared));
		assertTrue(e.getMessage().contains("today"), e.getMessage());

		clock.advance(Duration.ofHours(13)); // 12:00 -> 01:00 the next day
		assertDoesNotThrow(() -> guard.acquire(shared).close());
	}

	@Test
	void without_a_daily_budget_nothing_is_counted_per_day() {
		properties.setPlatformMaxCallsPerMinute(1000);
		properties.setPlatformMaxCallsPerDay(0);
		PlatformAiGuard guard = guard();
		for (int i = 0; i < 200; i++) {
			guard.acquire(shared).close();
		}
	}

	/* ---------- concurrency ---------- */

	@Test
	void at_most_the_configured_number_of_requests_are_in_flight_at_once() {
		properties.setPlatformMaxConcurrent(2);
		PlatformAiGuard guard = guard();
		Permit first = guard.acquire(shared);
		Permit second = guard.acquire(shared);

		LlmException e = refused(() -> guard.acquire(shared));
		assertTrue(e.getMessage().contains("busy"), e.getMessage());

		first.close();
		Permit third = guard.acquire(shared);
		second.close();
		third.close();
	}

	@Test
	void a_request_that_finds_no_free_slot_never_reached_the_provider_and_does_not_use_up_the_budget() {
		properties.setPlatformMaxCallsPerMinute(3);
		properties.setPlatformMaxConcurrent(1);
		PlatformAiGuard guard = guard();
		Permit first = guard.acquire(shared);

		refused(() -> guard.acquire(shared)); // busy: nothing was sent
		first.close();
		guard.acquire(shared).close();
		assertDoesNotThrow(() -> guard.acquire(shared).close(), "the refused request was not counted, so the third real request still fits");

		LlmException e = refused(() -> guard.acquire(shared));
		assertTrue(e.getMessage().contains("per minute"), "now the budget of three real requests is used: " + e.getMessage());
	}

	@Test
	void a_burst_of_simultaneous_requests_can_never_exceed_the_per_minute_budget() throws Exception {
		properties.setPlatformMaxCallsPerMinute(5);
		properties.setPlatformMaxConcurrent(64);
		properties.setPlatformWaitSeconds(5);
		PlatformAiGuard guard = guard();
		java.util.concurrent.atomic.AtomicInteger granted = new java.util.concurrent.atomic.AtomicInteger();
		java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(32);
		try {
			java.util.List<java.util.concurrent.Future<?>> all = new java.util.ArrayList<>();
			for (int i = 0; i < 32; i++) {
				all.add(pool.submit(() -> {
					go.await();
					try {
						guard.acquire(shared).close();
						granted.incrementAndGet();
					}
					catch (LlmException refusedRequest) {
						// expected for the requests beyond the budget
					}
					return null;
				}));
			}
			go.countDown();
			for (java.util.concurrent.Future<?> f : all) {
				f.get(30, java.util.concurrent.TimeUnit.SECONDS);
			}
		}
		finally {
			pool.shutdownNow();
		}
		assertEquals(5, granted.get(), "exactly the budget is granted, however many arrive at once");
	}

	@Test
	void closing_a_permit_twice_frees_only_one_slot() {
		properties.setPlatformMaxConcurrent(1);
		PlatformAiGuard guard = guard();
		Permit held = guard.acquire(shared);
		held.close();
		held.close();

		Permit next = guard.acquire(shared);
		refused(() -> guard.acquire(shared));
		next.close();
	}

	/* ---------- the provider's own stop signal ---------- */

	@Test
	void a_rate_limit_pauses_every_call_for_as_long_as_the_provider_asked() {
		PlatformAiGuard guard = guard();
		guard.onProviderLimit(shared, new LlmException(Failure.RATE_LIMITED, 429, "slow down", 45_000L));

		assertEquals(45, guard.pausedSeconds());
		LlmException e = refused(() -> guard.acquire(shared));
		assertTrue(e.getMessage().contains("paused"), e.getMessage());
		assertTrue(e.getMessage().contains("rate limit"), e.getMessage());

		clock.advance(Duration.ofSeconds(44));
		refused(() -> guard.acquire(shared));
		clock.advance(Duration.ofSeconds(2));
		assertEquals(0, guard.pausedSeconds());
		assertDoesNotThrow(() -> guard.acquire(shared).close());
	}

	@Test
	void without_a_hint_a_rate_limit_pauses_for_thirty_seconds_and_a_used_up_quota_for_ten_minutes() {
		PlatformAiGuard rate = guard();
		rate.onProviderLimit(shared, new LlmException(Failure.RATE_LIMITED, 429, "slow down"));
		assertEquals(30, rate.pausedSeconds());

		PlatformAiGuard quota = guard();
		quota.onProviderLimit(shared, new LlmException(Failure.QUOTA, 429, "daily quota"));
		assertEquals(600, quota.pausedSeconds());
		assertTrue(refusedMessage(quota).contains("quota or credits"));
	}

	@Test
	void a_shorter_later_hint_never_shortens_a_pause_that_is_already_running() {
		PlatformAiGuard guard = guard();
		guard.onProviderLimit(shared, new LlmException(Failure.QUOTA, 429, "daily quota", 300_000L));
		guard.onProviderLimit(shared, new LlmException(Failure.RATE_LIMITED, 429, "slow down", 5_000L));

		assertEquals(300, guard.pausedSeconds());
	}

	@Test
	void failures_that_are_not_a_limit_do_not_pause_anything() {
		PlatformAiGuard guard = guard();
		for (Failure f : new Failure[] { Failure.AUTH, Failure.PROVIDER_ERROR, Failure.TIMEOUT, Failure.NETWORK, Failure.BAD_RESPONSE, Failure.MODEL_UNAVAILABLE }) {
			guard.onProviderLimit(shared, new LlmException(f, 500, "x", 60_000L));
		}

		assertEquals(0, guard.pausedSeconds());
		assertDoesNotThrow(() -> guard.acquire(shared).close());
	}

	@Test
	void a_hint_is_never_shorter_than_one_second() {
		PlatformAiGuard guard = guard();
		guard.onProviderLimit(shared, new LlmException(Failure.RATE_LIMITED, 429, "slow down", 0L));

		assertEquals(1, guard.pausedSeconds());
	}

	@Test
	void a_reset_clears_the_pause_and_the_counters() {
		properties.setPlatformMaxCallsPerMinute(1);
		PlatformAiGuard guard = guard();
		guard.acquire(shared).close();
		guard.onProviderLimit(shared, new LlmException(Failure.QUOTA, 429, "quota"));
		refused(() -> guard.acquire(shared));

		guard.reset();

		assertEquals(0, guard.pausedSeconds());
		assertDoesNotThrow(() -> guard.acquire(shared).close());
	}

	private String refusedMessage(PlatformAiGuard guard) {
		return refused(() -> guard.acquire(shared)).getMessage();
	}
}
