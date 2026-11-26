package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * Turns the {@code fields} a model proposed for one operation into a validated, canonical payload. The same parser
 * reads the stored payload again when a pending operation is confirmed, so what is applied is exactly what passed
 * validation. Unknown fields are ignored and never stored. Anything out of range is refused with a sentence the user
 * can read.
 */
final class OperationParser {

	enum Type {
		CREATE_GOAL, UPDATE_GOAL, CREATE_EVENT, CREATE_INCOME, CREATE_EXPENSE, SET_PREFERENCES,
		CREATE_ENTITY, CREATE_ENTITY_ITEM, UPDATE_ENTITY_ITEM, DELETE_ENTITY_ITEM;

		boolean forIndividual() {
			return switch (this) {
				case CREATE_GOAL, UPDATE_GOAL, CREATE_EVENT, CREATE_INCOME, CREATE_EXPENSE, SET_PREFERENCES -> true;
				default -> false;
			};
		}

		boolean forEntity() {
			return switch (this) {
				case CREATE_ENTITY_ITEM, UPDATE_ENTITY_ITEM, DELETE_ENTITY_ITEM -> true;
				default -> false;
			};
		}

		/** Changes or removes something that already exists: always needs the user's confirmation. */
		boolean changesExisting() {
			return switch (this) {
				case UPDATE_GOAL, SET_PREFERENCES, UPDATE_ENTITY_ITEM, DELETE_ENTITY_ITEM -> true;
				default -> false;
			};
		}
	}

	/** A number in the payload that must come from the user's own words, with its unit. */
	record Fact(String field, BigDecimal value, Unit unit) {
		enum Unit { MONEY, HOURS, MINUTES, PERCENT, PROBABILITY }
	}

	record Parsed(Type type, Map<String, Object> payload, String summary, List<Fact> facts) {
	}

	static final class Rejected extends RuntimeException {
		Rejected(String message) {
			super(message);
		}
	}

	private static final Set<String> PRIORITIES = Set.of("HIGH", "MEDIUM", "LOW");
	private static final Set<String> STATUSES = Set.of("PLANNING", "IN_PROGRESS", "ON_HOLD", "COMPLETED");
	private static final Set<String> RECURRENCES = Set.of("WEEKLY", "BIWEEKLY", "MONTHLY", "ONCE");
	private static final Set<String> EVENT_TYPES = Set.of("FIXED", "FLEXIBLE");
	private static final Set<String> FREQUENCIES = Set.of("MONTHLY", "WEEKLY");
	private static final Set<String> KINDS = Set.of("OBJECTIVE", "COMMITMENT", "INFLOW", "OUTFLOW", "CAPACITY", "RESERVE", "RISK");
	private static final BigDecimal MAX_MONEY = new BigDecimal("9999999999.99");
	private static final BigDecimal WEEK = new BigDecimal("168");

	private OperationParser() {
	}

	static Type typeOf(String op) {
		try {
			return Type.valueOf(op == null ? "" : op.trim().toUpperCase(java.util.Locale.ROOT));
		}
		catch (IllegalArgumentException e) {
			throw new Rejected("\"" + op + "\" is not an operation Life Simulator can perform.");
		}
	}

	static Parsed parse(Type type, JsonNode fields) {
		ArgReader r = new ArgReader(type.name(), fields);
		Map<String, Object> p = new LinkedHashMap<>();
		List<Fact> facts = new ArrayList<>();
		String summary;
		switch (type) {
			case CREATE_GOAL, UPDATE_GOAL -> summary = goal(type, r, p, facts);
			case CREATE_EVENT -> summary = event(r, p, facts);
			case CREATE_INCOME, CREATE_EXPENSE -> summary = entry(type, r, p, facts);
			case SET_PREFERENCES -> summary = preferences(r, p, facts);
			case CREATE_ENTITY -> summary = entity(r, p);
			default -> summary = item(type, r, p, facts);
		}
		if (!r.errors().isEmpty()) {
			throw new Rejected(String.join(" ", r.errors().stream().map(OperationParser::tidy).toList()));
		}
		return new Parsed(type, p, summary, facts);
	}

	private static String tidy(String error) {
		int i = error.indexOf(": ");
		return i > 0 ? error.substring(i + 2) : error;
	}

	/* ---------- individual ---------- */

	private static String goal(Type type, ArgReader r, Map<String, Object> p, List<Fact> facts) {
		boolean create = type == Type.CREATE_GOAL;
		if (!create) {
			UUID id = uuid(r, "id", true);
			if (id != null) {
				p.put("id", id.toString());
			}
		}
		String title = r.string("title", create, 200);
		put(p, "title", title);
		put(p, "description", r.string("description", false, 10000));
		put(p, "category", r.string("category", false, 100));
		put(p, "priority", r.oneOf("priority", PRIORITIES, null));
		LocalDate date = r.date("targetDate");
		if (create && date == null && !r.has("targetDate")) {
			r.error("a target date is required for a goal.");
		}
		put(p, "targetDate", date == null ? null : date.toString());
		BigDecimal hours = r.decimal("requiredWeeklyHours", false, BigDecimal.ZERO, WEEK);
		BigDecimal budget = r.decimal("estimatedBudget", false, BigDecimal.ZERO, MAX_MONEY);
		put(p, "requiredWeeklyHours", hours);
		put(p, "estimatedBudget", budget);
		put(p, "status", r.oneOf("status", STATUSES, null));
		BigDecimal progress = r.decimal("progressPercent", false, BigDecimal.ZERO, BigDecimal.valueOf(100));
		put(p, "progressPercent", progress);
		fact(facts, "requiredWeeklyHours", hours, Fact.Unit.HOURS);
		fact(facts, "estimatedBudget", budget, Fact.Unit.MONEY);
		fact(facts, "progressPercent", progress, Fact.Unit.PERCENT);
		if (!create && p.size() <= 1) {
			r.error("nothing to change was given.");
		}
		String name = title != null ? title : "goal";
		return (create ? "New goal " : "Change goal ") + quote(name)
				+ (date != null ? ", target " + date : "") + (hours != null ? ", " + plain(hours) + " h/week" : "")
				+ (budget != null ? ", budget " + plain(budget) : "");
	}

	private static String event(ArgReader r, Map<String, Object> p, List<Fact> facts) {
		String title = r.string("title", true, 200);
		Integer day = r.integer("dayOfWeek", true, 0, 6);
		String time = r.string("startTime", true, 8);
		LocalTime start = null;
		if (time != null) {
			try {
				start = LocalTime.parse(time.length() == 5 ? time : time.substring(0, Math.min(8, time.length())));
			}
			catch (DateTimeParseException e) {
				r.error("startTime must look like 14:30.");
			}
		}
		Integer minutes = r.integer("durationMinutes", true, 15, 1440);
		put(p, "title", title);
		put(p, "dayOfWeek", day);
		put(p, "startTime", start == null ? null : start.toString());
		put(p, "durationMinutes", minutes);
		put(p, "recurrence", r.oneOf("recurrence", RECURRENCES, null));
		put(p, "eventType", r.oneOf("eventType", EVENT_TYPES, null));
		put(p, "category", r.string("category", false, 100));
		put(p, "priority", r.oneOf("priority", PRIORITIES, null));
		if (minutes != null) {
			facts.add(new Fact("durationMinutes", BigDecimal.valueOf(minutes), Fact.Unit.MINUTES));
		}
		String[] days = {"Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"};
		return "New commitment " + quote(title == null ? "commitment" : title) + (day == null ? "" : " on " + days[day])
				+ (start == null ? "" : " at " + start) + (minutes == null ? "" : " for " + minutes + " min");
	}

	private static String entry(Type type, ArgReader r, Map<String, Object> p, List<Fact> facts) {
		String title = r.string("title", true, 200);
		BigDecimal amount = r.decimal("amount", true, new BigDecimal("0.01"), MAX_MONEY);
		String frequency = r.oneOf("frequency", FREQUENCIES, null);
		if (frequency == null && !r.has("frequency")) {
			r.error("a frequency (MONTHLY or WEEKLY) is required.");
		}
		put(p, "title", title);
		put(p, "amount", amount);
		put(p, "frequency", frequency);
		put(p, "category", r.string("category", false, 100));
		fact(facts, "amount", amount, Fact.Unit.MONEY);
		String kind = type == Type.CREATE_INCOME ? "income" : "expense";
		return "New " + kind + " " + quote(title == null ? kind : title) + (amount == null ? "" : ", " + plain(amount))
				+ (frequency == null ? "" : " " + frequency.toLowerCase(java.util.Locale.ROOT));
	}

	private static String preferences(ArgReader r, Map<String, Object> p, List<Fact> facts) {
		BigDecimal capacity = r.decimal("weeklyCapacityHours", false, BigDecimal.ZERO, WEEK);
		BigDecimal savings = r.decimal("savingsTarget", false, BigDecimal.ZERO, MAX_MONEY);
		put(p, "weeklyCapacityHours", capacity);
		put(p, "savingsTarget", savings);
		fact(facts, "weeklyCapacityHours", capacity, Fact.Unit.HOURS);
		fact(facts, "savingsTarget", savings, Fact.Unit.MONEY);
		if (capacity == null && savings == null) {
			r.error("give a weekly capacity, a savings target or both.");
		}
		return "Change preferences" + (capacity == null ? "" : ", weekly capacity " + plain(capacity) + " h")
				+ (savings == null ? "" : ", savings target " + plain(savings));
	}

	/* ---------- entities ---------- */

	private static String entity(ArgReader r, Map<String, Object> p) {
		String name = r.string("name", true, 200);
		String type = r.oneOf("entityType", Set.of("COMPANY", "PLATFORM"), null);
		if (type == null && !r.has("entityType")) {
			r.error("entityType (COMPANY or PLATFORM) is required.");
		}
		put(p, "name", name);
		put(p, "entityType", type);
		put(p, "description", r.string("description", false, 2000));
		return "New " + (type == null ? "entity" : type.toLowerCase(java.util.Locale.ROOT)) + " " + quote(name == null ? "entity" : name);
	}

	private static String item(Type type, ArgReader r, Map<String, Object> p, List<Fact> facts) {
		boolean create = type == Type.CREATE_ENTITY_ITEM;
		String kind = r.oneOf("kind", KINDS, null);
		UUID id = create ? null : uuid(r, "id", false);
		String name = r.string("name", create || id == null, 200);
		if (kind == null && (create || id == null)) {
			r.error("kind is required.");
		}
		put(p, "kind", kind);
		put(p, "name", name);
		if (id != null) {
			p.put("id", id.toString());
		}
		if (type != Type.DELETE_ENTITY_ITEM) {
			BigDecimal amount = r.decimal("amount", false, BigDecimal.ZERO, MAX_MONEY);
			BigDecimal hours = r.decimal("hours", false, BigDecimal.ZERO, new BigDecimal("10000000"));
			BigDecimal progress = r.decimal("progressPercent", false, BigDecimal.ZERO, BigDecimal.valueOf(100));
			BigDecimal probability = r.decimal("probability", false, BigDecimal.ZERO, BigDecimal.ONE);
			put(p, "amount", amount);
			put(p, "hours", hours);
			put(p, "priority", r.oneOf("priority", PRIORITIES, null));
			put(p, "status", r.oneOf("status", STATUSES, null));
			LocalDate date = r.date("targetDate");
			put(p, "targetDate", date == null ? null : date.toString());
			put(p, "progressPercent", progress);
			put(p, "probability", probability);
			put(p, "dependsOn", r.string("dependsOn", false, 200));
			put(p, "notes", r.string("notes", false, 2000));
			fact(facts, "amount", amount, Fact.Unit.MONEY);
			fact(facts, "hours", hours, Fact.Unit.HOURS);
			fact(facts, "progressPercent", progress, Fact.Unit.PERCENT);
			fact(facts, "probability", probability, Fact.Unit.PROBABILITY);
			if (!create && p.keySet().stream().noneMatch(k -> !Set.of("kind", "name", "id").contains(k))) {
				r.error("nothing to change was given.");
			}
		}
		String verb = switch (type) {
			case CREATE_ENTITY_ITEM -> "New ";
			case UPDATE_ENTITY_ITEM -> "Change ";
			default -> "Delete ";
		};
		return verb + (kind == null ? "item" : kind.toLowerCase(java.util.Locale.ROOT)) + " " + quote(name == null ? "(by id)" : name)
				+ (p.get("amount") == null ? "" : ", " + plain((BigDecimal) p.get("amount")))
				+ (p.get("hours") == null ? "" : ", " + plain((BigDecimal) p.get("hours")) + " h/week");
	}

	/* ---------- helpers ---------- */

	private static UUID uuid(ArgReader r, String key, boolean required) {
		String v = r.string(key, required, 60);
		if (v == null) {
			return null;
		}
		try {
			return UUID.fromString(v);
		}
		catch (IllegalArgumentException e) {
			r.error("\"" + key + "\" is not a valid id.");
			return null;
		}
	}

	private static void put(Map<String, Object> p, String key, Object value) {
		if (value != null) {
			p.put(key, value);
		}
	}

	private static void fact(List<Fact> facts, String field, BigDecimal value, Fact.Unit unit) {
		if (value != null && value.signum() != 0) {
			facts.add(new Fact(field, value, unit));
		}
	}

	private static String quote(String s) {
		return "\u201C" + s + "\u201D";
	}

	private static String plain(BigDecimal v) {
		return v.stripTrailingZeros().toPlainString();
	}
}
