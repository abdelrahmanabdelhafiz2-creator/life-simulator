package com.novaris.lifesimulator.service.decision;

import java.util.List;

/** What happened to the changes of one extraction or one manual update. */
public record ApplyResult(int applied, int unchanged, int conflicts, List<Rejection> rejected, List<String> summaries, long version) {

	/** A change that was refused, with the reason in words. */
	public record Rejection(String field, String itemName, String reason) {
	}

	public ApplyResult {
		rejected = rejected == null ? List.of() : List.copyOf(rejected);
		summaries = summaries == null ? List.of() : List.copyOf(summaries);
	}
}
