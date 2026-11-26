package com.novaris.lifesimulator.service.decision;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * An immutable, in-memory copy of one decision sheet as it was read from the database at one version. The pure
 * {@link DecisionModelAssembler} works on this, so the translation from "what the user told us" to "what the engine
 * calculates" can be tested without a database.
 */
public record SheetData(Header header, Map<String, Value> scalars, List<Item> items) {

	public SheetData {
		scalars = scalars == null ? Map.of() : Map.copyOf(scalars);
		items = items == null ? List.of() : List.copyOf(items);
	}

	/** {@code currencyCode}: the ISO 4217 code the user used for the sheet's money figures, or null when none was named. */
	public record Header(UUID id, UUID conversationId, String objective, String objectiveSource, String decisionType, long version, String currencyCode) {

		public Header(UUID id, UUID conversationId, String objective, String objectiveSource, String decisionType, long version) {
			this(id, conversationId, objective, objectiveSource, decisionType, version, null);
		}
	}

	/** One stored value. {@code state} is KNOWN, UNKNOWN or NOT_APPLICABLE; the payload fields are null unless KNOWN. */
	public record Value(String state, BigDecimal number, String text, LocalDate date, String certainty, String source,
			UUID sourceMessageId, String evidence, long writtenVersion, Instant updatedAt) {

		public static final String KNOWN = "KNOWN";
		public static final String UNKNOWN = "UNKNOWN";
		public static final String NOT_APPLICABLE = "NOT_APPLICABLE";

		public boolean known() {
			return KNOWN.equals(state);
		}

		/** A short, stable text of the value for history and conflicts. */
		public String display() {
			if (!known()) {
				return state.equals(UNKNOWN) ? "unknown" : "not applicable";
			}
			if (number != null) {
				return number.stripTrailingZeros().toPlainString();
			}
			if (date != null) {
				return date.toString();
			}
			return text;
		}

		/** Whether two values say the same thing (same state and same payload; provenance is ignored). */
		public boolean sameAs(Value other) {
			if (other == null || !state.equals(other.state)) {
				return false;
			}
			if (!known()) {
				return true;
			}
			if (number != null) {
				return other.number != null && number.compareTo(other.number) == 0;
			}
			if (date != null) {
				return date.equals(other.date);
			}
			return text != null && text.equalsIgnoreCase(other.text);
		}
	}

	public record Item(UUID id, String kind, String name, Map<String, Value> fields) {
		public Item {
			fields = fields == null ? Map.of() : new LinkedHashMap<>(fields);
		}

		public Value field(String key) {
			return fields.get(key);
		}

		public BigDecimal number(String key) {
			Value v = fields.get(key);
			return v != null && v.known() ? v.number() : null;
		}
	}

	public Value scalar(String key) {
		return scalars.get(key);
	}

	public BigDecimal number(String key) {
		Value v = scalars.get(key);
		return v != null && v.known() ? v.number() : null;
	}
}
