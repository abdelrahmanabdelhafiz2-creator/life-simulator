package com.novaris.lifesimulator.service.decision;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The catalogue of what a decision sheet can hold. Every field has a justified role in the deterministic engine (or, for
 * constraints and circumstances, in the explanation), a type, a unit and bounds. Nothing outside this catalogue can be
 * stored, whether it comes from a model or from a form, so a model cannot invent a field and the engine never meets a
 * value it does not understand.
 */
public final class DecisionFields {

	public enum Type { NUMBER, TEXT, DATE }

	public enum Unit { HOURS_PER_WEEK, MONEY_PER_MONTH, MONEY, PERCENT, PROBABILITY, MONTHS, NONE }

	/** Where a field lives: on the sheet itself or on an item of one kind. */
	public enum Scope { SHEET, COMMITMENT, OBJECTIVE, RISK, ALTERNATIVE, CONSTRAINT, CIRCUMSTANCE }

	public record Def(Scope scope, String key, Type type, Unit unit, String label, BigDecimal min, BigDecimal max, Set<String> allowed,
			boolean integral, String help) {
		public boolean isMoneyPerMonth() {
			return unit == Unit.MONEY_PER_MONTH;
		}
	}

	/** A value proposed for a field, before it is validated. Exactly one of the three payloads is set for a known value. */
	public record FieldInput(BigDecimal number, String text, LocalDate date) {
	}

	/** The reason a proposed value was refused. Safe to show. */
	public static final class Rejected extends RuntimeException {
		public Rejected(String message) {
			super(message);
		}
	}

	public static final BigDecimal MAX_MONEY = new BigDecimal("999999999999.99");
	public static final Set<String> PRIORITIES = Set.of("HIGH", "MEDIUM", "LOW");
	public static final Set<String> STATUSES = Set.of("PLANNING", "IN_PROGRESS", "ON_HOLD", "COMPLETED");
	public static final Set<String> DECISION_TYPES = Set.of("JOB_CHANGE", "MAJOR_PURCHASE", "EDUCATION", "RELOCATION", "BUSINESS",
			"FINANCIAL_PLAN", "TIME_MANAGEMENT", "GENERAL", "SAVINGS_GOAL");
	public static final Set<String> ITEM_KINDS = Set.of("COMMITMENT", "OBJECTIVE", "RISK", "ALTERNATIVE", "CONSTRAINT", "CIRCUMSTANCE");

	private static final BigDecimal ZERO = BigDecimal.ZERO;
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final List<Def> ALL = new ArrayList<>();
	private static final Map<String, Def> BY_ID = new LinkedHashMap<>();

	private static void def(Scope scope, String key, Type type, Unit unit, String label, BigDecimal min, BigDecimal max, Set<String> allowed,
			boolean integral, String help) {
		Def d = new Def(scope, key, type, unit, label, min, max, allowed, integral, help);
		ALL.add(d);
		BY_ID.put(scope + ":" + key, d);
	}

	static {
		// The sheet itself: the figures the engine needs for the whole decision.
		def(Scope.SHEET, "WEEKLY_CAPACITY_HOURS", Type.NUMBER, Unit.HOURS_PER_WEEK, "Weekly time available for everything", ZERO, null, null, false,
				"Hours per week you can put into commitments and goals.");
		def(Scope.SHEET, "MONTHLY_INFLOW", Type.NUMBER, Unit.MONEY_PER_MONTH, "Monthly income", ZERO, MAX_MONEY, null, false,
				"Money coming in per month.");
		def(Scope.SHEET, "MONTHLY_OUTFLOW", Type.NUMBER, Unit.MONEY_PER_MONTH, "Monthly expenses", ZERO, MAX_MONEY, null, false,
				"Money going out per month.");
		def(Scope.SHEET, "RESERVE_TARGET", Type.NUMBER, Unit.MONEY_PER_MONTH, "Monthly savings target", ZERO, MAX_MONEY, null, false,
				"How much you want to put aside each month.");
		def(Scope.SHEET, "OPENING_BALANCE", Type.NUMBER, Unit.MONEY, "Savings or cash you have now", MAX_MONEY.negate(), MAX_MONEY, null, false,
				"The balance the long-term projection starts from.");
		def(Scope.SHEET, "HORIZON_MONTHS", Type.NUMBER, Unit.MONTHS, "How far ahead to look (months)", BigDecimal.ONE, BigDecimal.valueOf(60), null, true,
				"The horizon of the long-term projection, 1 to 60 months. For a savings goal: the months within which the amount should be saved.");
		def(Scope.SHEET, "SAVINGS_TARGET", Type.NUMBER, Unit.MONEY, "Amount you want to save", ZERO, MAX_MONEY, null, false,
				"The total amount of a savings goal (one amount, not per month). The months to reach it are HORIZON_MONTHS.");

		def(Scope.COMMITMENT, "HOURS_PER_WEEK", Type.NUMBER, Unit.HOURS_PER_WEEK, "Hours per week", ZERO, null, null, false, "Time this takes every week.");

		def(Scope.OBJECTIVE, "HOURS_PER_WEEK", Type.NUMBER, Unit.HOURS_PER_WEEK, "Hours per week", ZERO, null, null, false, "Time it needs every week.");
		def(Scope.OBJECTIVE, "COST", Type.NUMBER, Unit.MONEY, "One-time cost", ZERO, MAX_MONEY, null, false, "What it costs once.");
		def(Scope.OBJECTIVE, "PRIORITY", Type.TEXT, Unit.NONE, "Priority", null, null, PRIORITIES, false, "HIGH, MEDIUM or LOW.");
		def(Scope.OBJECTIVE, "STATUS", Type.TEXT, Unit.NONE, "Status", null, null, STATUSES, false, "PLANNING, IN_PROGRESS, ON_HOLD or COMPLETED.");
		def(Scope.OBJECTIVE, "TARGET_DATE", Type.DATE, Unit.NONE, "Target date", null, null, null, false, "When it should be done.");
		def(Scope.OBJECTIVE, "PROGRESS_PERCENT", Type.NUMBER, Unit.PERCENT, "Progress (%)", ZERO, HUNDRED, null, false, "How much is already done.");
		def(Scope.OBJECTIVE, "DEPENDS_ON", Type.TEXT, Unit.NONE, "Needs this goal first", null, null, null, false, "The name of another goal that must be done first.");

		def(Scope.RISK, "PROBABILITY", Type.NUMBER, Unit.PROBABILITY, "Probability (0 to 1)", ZERO, BigDecimal.ONE, null, false,
				"Only when you gave one. Life Simulator never invents it.");
		def(Scope.RISK, "MONTHLY_IMPACT", Type.NUMBER, Unit.MONEY_PER_MONTH, "Cost per month if it happens", ZERO, MAX_MONEY, null, false, "Money lost per month.");
		def(Scope.RISK, "WEEKLY_HOURS_IMPACT", Type.NUMBER, Unit.HOURS_PER_WEEK, "Extra hours per week if it happens", ZERO, null, null, false, "Time lost per week.");

		def(Scope.ALTERNATIVE, "NEW_MONTHLY_INFLOW", Type.NUMBER, Unit.MONEY_PER_MONTH, "Monthly income with this option", ZERO, MAX_MONEY, null, false,
				"Your total monthly income if you choose this option.");
		def(Scope.ALTERNATIVE, "NEW_MONTHLY_OUTFLOW", Type.NUMBER, Unit.MONEY_PER_MONTH, "Monthly expenses with this option", ZERO, MAX_MONEY, null, false,
				"Your total monthly expenses if you choose this option.");
		def(Scope.ALTERNATIVE, "ADDED_WEEKLY_HOURS", Type.NUMBER, Unit.HOURS_PER_WEEK, "Extra hours per week with this option", ZERO, null, null, false,
				"Time this option adds to your week.");
		def(Scope.ALTERNATIVE, "ONE_TIME_COST", Type.NUMBER, Unit.MONEY, "One-time cost of this option", ZERO, MAX_MONEY, null, false, "What it costs once.");
		def(Scope.ALTERNATIVE, "START_MONTH", Type.NUMBER, Unit.MONTHS, "Starts in month", ZERO, BigDecimal.valueOf(60), null, true, "Months from now, 0 to 60.");

		def(Scope.CONSTRAINT, "NOTE", Type.TEXT, Unit.NONE, "Note", null, null, null, false, "Anything that limits the decision.");
		def(Scope.CIRCUMSTANCE, "NOTE", Type.TEXT, Unit.NONE, "Note", null, null, null, false, "A relevant fact about your situation.");
	}

	private DecisionFields() {
	}

	public static List<Def> all() {
		return List.copyOf(ALL);
	}

	public static List<Def> forScope(Scope scope) {
		return ALL.stream().filter(d -> d.scope() == scope).toList();
	}

	public static Optional<Def> find(Scope scope, String key) {
		if (scope == null || key == null) {
			return Optional.empty();
		}
		return Optional.ofNullable(BY_ID.get(scope + ":" + key.trim().toUpperCase(Locale.ROOT)));
	}

	public static Optional<Scope> scopeOfKind(String kind) {
		if (kind == null) {
			return Optional.empty();
		}
		String k = kind.trim().toUpperCase(Locale.ROOT);
		return ITEM_KINDS.contains(k) ? Optional.of(Scope.valueOf(k)) : Optional.empty();
	}

	/** Largest weekly hours that make sense for the subject (an individual has 168 hours in a week). */
	public static BigDecimal maxHours(DomainConfiguration domain) {
		return domain.maxCapacity();
	}

	/** Converts an amount stated for another period to a monthly one: weekly x 52 / 12, yearly / 12 (the project's single rule). */
	public static BigDecimal toMonthly(BigDecimal amount, String period) {
		String p = period == null ? "MONTH" : period.trim().toUpperCase(Locale.ROOT);
		return switch (p) {
			case "MONTH", "" -> amount;
			case "WEEK" -> amount.multiply(BigDecimal.valueOf(52)).divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
			case "YEAR" -> amount.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
			default -> throw new Rejected("The period \"" + period + "\" is not supported; use MONTH, WEEK or YEAR.");
		};
	}

	/**
	 * Checks a proposed value against the field's type, unit and bounds and returns it in its stored form (money and hours
	 * at two decimals, probability at four, whole months as integers). Throws {@link Rejected} with a reason otherwise.
	 */
	public static FieldInput validate(Def def, FieldInput in, DomainConfiguration domain) {
		if (in == null) {
			throw new Rejected(def.label() + " needs a value.");
		}
		switch (def.type()) {
			case NUMBER: {
				if (in.number() == null) {
					throw new Rejected(def.label() + " must be a number.");
				}
				BigDecimal v = in.number();
				BigDecimal min = def.min();
				BigDecimal max = def.unit() == Unit.HOURS_PER_WEEK ? maxHours(domain) : def.max();
				if (def.integral() && v.stripTrailingZeros().scale() > 0) {
					throw new Rejected(def.label() + " must be a whole number.");
				}
				v = def.integral() ? v.setScale(0, RoundingMode.UNNECESSARY)
						: def.unit() == Unit.PROBABILITY ? v.setScale(4, RoundingMode.HALF_UP) : v.setScale(2, RoundingMode.HALF_UP);
				if (min != null && v.compareTo(min) < 0 || max != null && v.compareTo(max) > 0) {
					throw new Rejected(def.label() + " must be between " + (min == null ? "" : min.stripTrailingZeros().toPlainString()) + " and "
							+ (max == null ? "" : max.stripTrailingZeros().toPlainString()) + ".");
				}
				return new FieldInput(v, null, null);
			}
			case DATE: {
				LocalDate d = in.date();
				if (d == null) {
					throw new Rejected(def.label() + " must be a date (YYYY-MM-DD).");
				}
				if (d.getYear() < 1990 || d.getYear() > 2200) {
					throw new Rejected(def.label() + " must be a date between 1990 and 2200.");
				}
				return new FieldInput(null, null, d);
			}
			default: {
				String s = in.text() == null ? "" : in.text().replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
				if (s.isEmpty()) {
					throw new Rejected(def.label() + " needs a value.");
				}
				if (def.allowed() != null) {
					String up = s.toUpperCase(Locale.ROOT).replace(' ', '_');
					if (!def.allowed().contains(up)) {
						throw new Rejected(def.label() + " must be one of " + new java.util.TreeSet<>(def.allowed()) + ".");
					}
					return new FieldInput(null, up, null);
				}
				int max = def.key().equals("NOTE") ? 500 : 200;
				if (s.length() > max) {
					throw new Rejected(def.label() + " is longer than " + max + " characters.");
				}
				return new FieldInput(null, s, null);
			}
		}
	}
}
