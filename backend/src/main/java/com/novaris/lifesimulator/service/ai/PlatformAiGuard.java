package com.novaris.lifesimulator.service.ai;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;
import com.novaris.lifesimulator.service.ai.ProviderConfig.Source;

/**
 * Protects the one shared, free-tier OpenRouter key of the platform. It limits, for every account together, how many
 * requests are in flight and how many are sent per minute (and optionally per UTC day), and it pauses all calls after
 * the provider itself said "stop" (HTTP 429 or 402), for as long as the provider asked. Nothing is retried here: a
 * refused request is reported to the caller, who still has every deterministic calculation available.
 *
 * <p>It applies only to the system provider of type OPENROUTER. Personal providers and other system providers have
 * their own limits and are not touched.
 */
@Component
public class PlatformAiGuard {

	private static final Logger log = LoggerFactory.getLogger(PlatformAiGuard.class);
	private static final long MINUTE = 60_000;
	private static final long DEFAULT_RATE_PAUSE_MILLIS = 30_000;
	private static final long DEFAULT_QUOTA_PAUSE_MILLIS = 10 * 60_000;

	/** A slot on the shared provider; closing it frees the concurrency slot. */
	public interface Permit extends AutoCloseable {
		@Override
		void close();
	}

	private static final Permit NO_PERMIT = () -> { };

	private final AiProperties properties;
	private final Clock clock;
	private final Semaphore concurrent;
	private final Deque<Long> minuteWindow = new ArrayDeque<>();
	private LocalDate dayOfCount = LocalDate.MIN;
	private int dayCount;
	private volatile long pausedUntilMillis;
	private volatile String pausedBecause = "";

	public PlatformAiGuard(AiProperties properties, Clock clock) {
		this.properties = properties;
		this.clock = clock;
		this.concurrent = new Semaphore(properties.getPlatformMaxConcurrent(), true);
	}

	/** Whether the guard applies to this provider at all. */
	public static boolean guards(ProviderConfig config) {
		return config != null && config.source() == Source.SYSTEM && config.type() == ProviderType.OPENROUTER;
	}

	/** Takes a slot for one provider request, or throws {@link Failure#PLATFORM_LIMIT} without contacting anything. */
	public Permit acquire(ProviderConfig config) {
		if (!guards(config)) {
			return NO_PERMIT;
		}
		long now = clock.millis();
		if (now < pausedUntilMillis) {
			throw busy("The platform's AI provider is paused for about " + Math.max(1, (pausedUntilMillis - now + 999) / 1000)
					+ " s because it reported a limit (" + pausedBecause + ").");
		}
		synchronized (this) {
			while (!minuteWindow.isEmpty() && now - minuteWindow.peekFirst() >= MINUTE) {
				minuteWindow.pollFirst();
			}
			if (minuteWindow.size() >= properties.getPlatformMaxCallsPerMinute()) {
				long wait = Math.max(1, (MINUTE - (now - minuteWindow.peekFirst()) + 999) / 1000);
				throw busy("The platform's AI provider is serving as many requests per minute as its free tier allows. Try again in about " + wait + " s.");
			}
			int dayLimit = properties.getPlatformMaxCallsPerDay();
			if (dayLimit > 0) {
				LocalDate today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate();
				if (!today.equals(dayOfCount)) {
					dayOfCount = today;
					dayCount = 0;
				}
				if (dayCount >= dayLimit) {
					throw busy("The platform's AI provider has used its budget of " + dayLimit + " requests for today (UTC). It resets at midnight UTC.");
				}
			}
			// The slot is reserved in the same step as the check, so a burst of simultaneous requests can never exceed the budget.
			minuteWindow.addLast(now);
			if (dayLimit > 0) {
				dayCount++;
			}
		}
		boolean got;
		try {
			got = concurrent.tryAcquire(properties.getPlatformWaitSeconds(), TimeUnit.SECONDS);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			giveBack(now);
			throw busy("The request was interrupted while waiting for the platform's AI provider.");
		}
		if (!got) {
			giveBack(now);
			throw busy("The platform's AI provider is busy with other requests. Try again in a moment.");
		}
		return new Permit() {
			private boolean closed;

			@Override
			public synchronized void close() {
				if (!closed) {
					closed = true;
					concurrent.release();
				}
			}
		};
	}

	/** A request that never reached the provider (no free slot) does not count against the budgets. */
	private synchronized void giveBack(long reservedAt) {
		minuteWindow.removeLastOccurrence(reservedAt);
		if (properties.getPlatformMaxCallsPerDay() > 0 && dayCount > 0) {
			dayCount--;
		}
	}

	/** Pauses every call after the provider reported a rate limit, a used-up quota or missing credits. */
	public void onProviderLimit(ProviderConfig config, LlmException e) {
		if (!guards(config)) {
			return;
		}
		Failure f = e.failure();
		if (f != Failure.RATE_LIMITED && f != Failure.QUOTA) {
			return;
		}
		long pause = e.retryAfterMillis() != null ? Math.max(1_000, e.retryAfterMillis())
				: f == Failure.QUOTA ? DEFAULT_QUOTA_PAUSE_MILLIS : DEFAULT_RATE_PAUSE_MILLIS;
		pausedUntilMillis = Math.max(pausedUntilMillis, clock.millis() + pause);
		pausedBecause = f == Failure.QUOTA ? "quota or credits" : "rate limit";
		log.warn("ai_platform_paused reason={} seconds={}", pausedBecause, pause / 1000);
	}

	/** Seconds the shared provider is still paused for, 0 when it is not. */
	public long pausedSeconds() {
		return Math.max(0, (pausedUntilMillis - clock.millis() + 999) / 1000);
	}

	/** Clears a pause (used by tests and by an operator-triggered reset). */
	public void reset() {
		pausedUntilMillis = 0;
		synchronized (this) {
			minuteWindow.clear();
			dayCount = 0;
		}
	}

	private static LlmException busy(String message) {
		return new LlmException(Failure.PLATFORM_LIMIT, message + " Your saved data and every calculation are unaffected.");
	}
}
