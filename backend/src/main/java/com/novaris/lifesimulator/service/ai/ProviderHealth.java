package com.novaris.lifesimulator.service.ai;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Remembers the outcome of the most recent call or test per provider endpoint and model, so status screens can
 * show what is actually known instead of guessing. Keys never contain credentials. Memory is bounded.
 */
@Component
public class ProviderHealth {

	public enum State { READY, UNAVAILABLE, UNKNOWN }

	public record Entry(State state, String message, Instant checkedAt) {
		static final Entry UNKNOWN = new Entry(State.UNKNOWN, "Not checked yet.", null);
	}

	private static final int MAX_ENTRIES = 500;
	private final Map<String, Entry> entries = new ConcurrentHashMap<>();

	static String key(ProviderConfig config, String scope) {
		return scope + "|" + config.type() + "|" + config.baseUrl() + "|" + config.model();
	}

	public Entry get(ProviderConfig config, String scope) {
		return entries.getOrDefault(key(config, scope), Entry.UNKNOWN);
	}

	public void markReady(ProviderConfig config, String scope) {
		put(key(config, scope), new Entry(State.READY, "The last request succeeded.", Instant.now()));
	}

	public void markFailed(ProviderConfig config, String scope, LlmException failure) {
		put(key(config, scope), new Entry(State.UNAVAILABLE, failure.getMessage(), Instant.now()));
	}

	private void put(String key, Entry entry) {
		if (entries.size() >= MAX_ENTRIES && !entries.containsKey(key)) {
			entries.clear();
		}
		entries.put(key, entry);
	}
}
