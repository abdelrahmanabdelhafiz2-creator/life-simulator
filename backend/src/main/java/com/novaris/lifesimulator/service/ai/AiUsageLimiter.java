package com.novaris.lifesimulator.service.ai;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.config.AiProperties;
import com.novaris.lifesimulator.service.ai.LlmException.Failure;

/**
 * A per-account budget of AI requests per minute. Every account may register freely and the platform provider's key
 * and quota belong to the operator, so without a limit one account could exhaust them with a loop. The window is a
 * sliding minute kept in memory (it resets on restart, which is acceptable for a cost guard). It counts attempts, not
 * successes, so a failing provider cannot be hammered either. Calculations that need no provider are never limited.
 */
@Component
public class AiUsageLimiter {

	private static final long WINDOW_MILLIS = 60_000;
	private static final int PRUNE_THRESHOLD = 5_000;

	private final AiProperties properties;
	private final Clock clock;
	private final Map<UUID, Deque<Long>> windows = new ConcurrentHashMap<>();

	public AiUsageLimiter(AiProperties properties, Clock clock) {
		this.properties = properties;
		this.clock = clock;
	}

	/** Takes one request from the account's budget or throws {@link Failure#LOCAL_LIMIT} (nothing is then sent anywhere). */
	public void acquire(UUID userId) {
		int limit = properties.getMaxCallsPerMinute();
		long now = clock.millis();
		Deque<Long> window = windows.computeIfAbsent(userId, k -> new ArrayDeque<>());
		synchronized (window) {
			while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MILLIS) {
				window.pollFirst();
			}
			if (window.size() >= limit) {
				long waitSeconds = Math.max(1, (WINDOW_MILLIS - (now - window.peekFirst()) + 999) / 1000);
				throw new LlmException(Failure.LOCAL_LIMIT, "You have used all " + limit + " AI requests allowed per minute. Try again in about "
						+ waitSeconds + " s. Your saved data and every calculation are unaffected.");
			}
			window.addLast(now);
		}
		if (windows.size() > PRUNE_THRESHOLD) {
			prune(now);
		}
	}

	/** The same budget for settings screens that call a provider on request (connection tests, model lists). */
	public void acquireForRequest(UUID userId) {
		try {
			acquire(userId);
		}
		catch (LlmException e) {
			throw LlmErrors.toApi(e);
		}
	}

	private void prune(long now) {
		windows.entrySet().removeIf(e -> {
			Deque<Long> w = e.getValue();
			synchronized (w) {
				return w.isEmpty() || now - w.peekLast() >= WINDOW_MILLIS;
			}
		});
	}
}
