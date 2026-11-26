package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.AlternativeScore;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.CriterionScore;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DecisionComparison;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Metrics;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;

/**
 * Multi-criteria comparison of decision alternatives. Each alternative (the current plan plus up to
 * {@value SimulationEngine#MAX_SCENARIOS} scenarios) is simulated by {@link SimulationEngine}; the results are
 * normalized per criterion across the alternatives (min-max, 0 to 1, in the direction that is better) and combined with
 * weights.
 *
 * <p>Criteria come from a fixed catalog of exact engine metrics ({@link #CATALOG}); each has a documented direction
 * ({@link #lowerIsBetter}): {@code TIME_BALANCE}, {@code MONTHLY_BALANCE}, {@code RESERVE_GAP}, {@code AVAILABLE_HOURS}
 * and {@code MONTHLY_INFLOW} (higher is better), {@code CONFLICT_COUNT}, {@code REQUIRED_HOURS} and
 * {@code MONTHLY_OUTFLOW} (lower is better). A criterion counts when it is given a weight above zero. Without any
 * weight the default three (time balance, monthly balance, conflicts) count equally; the result says so.
 * The score is a decision aid that makes trade-offs visible, not an objective truth: it shows every raw value, the
 * weights and each criterion's contribution, and tests whether the top alternative survives dropping or doubling each
 * criterion's weight.
 */
public final class DecisionScorer {

	public static final String TIME_BALANCE = "TIME_BALANCE";
	public static final String MONTHLY_BALANCE = "MONTHLY_BALANCE";
	public static final String CONFLICT_COUNT = "CONFLICT_COUNT";
	/** Weekly hours left after commitments (higher is better). */
	public static final String AVAILABLE_HOURS = "AVAILABLE_HOURS";
	/** Weekly hours the active objectives need (lower is better). */
	public static final String REQUIRED_HOURS = "REQUIRED_HOURS";
	public static final String MONTHLY_INFLOW = "MONTHLY_INFLOW";
	/** Monthly money out (lower is better). */
	public static final String MONTHLY_OUTFLOW = "MONTHLY_OUTFLOW";
	/** Monthly balance minus the reserve target (higher is better). */
	public static final String RESERVE_GAP = "RESERVE_GAP";
	/** The criteria used when nobody chooses any: the three that summarise whether the plan works. */
	public static final List<String> CRITERIA = List.of(TIME_BALANCE, MONTHLY_BALANCE, CONFLICT_COUNT);
	/**
	 * Every criterion that can be weighted: exact engine metrics with a fixed, documented direction. A criterion is
	 * used when it is given a weight above zero; criteria are never invented or defined by formula.
	 */
	public static final List<String> CATALOG = List.of(TIME_BALANCE, MONTHLY_BALANCE, CONFLICT_COUNT, RESERVE_GAP, AVAILABLE_HOURS,
			REQUIRED_HOURS, MONTHLY_INFLOW, MONTHLY_OUTFLOW);
	public static final String BASELINE_NAME = "Current plan (no change)";

	private static final BigDecimal ONE = BigDecimal.ONE.setScale(4);

	private DecisionScorer() {
	}

	/** True when a smaller value is the better one for this criterion. */
	public static boolean lowerIsBetter(String criterion) {
		return CONFLICT_COUNT.equals(criterion) || REQUIRED_HOURS.equals(criterion) || MONTHLY_OUTFLOW.equals(criterion);
	}

	/** The criteria that count for these weights: those above zero, in catalog order; the default three when none are given. */
	static List<String> activeCriteria(Map<String, BigDecimal> given) {
		return activeCriteria(given, CATALOG);
	}

	/** As above, restricted to the criteria that can be calculated for every alternative ({@code usable}). */
	static List<String> activeCriteria(Map<String, BigDecimal> given, List<String> usable) {
		List<String> defaults = CRITERIA.stream().filter(usable::contains).toList();
		if (given == null) {
			return defaults;
		}
		List<String> chosen = CATALOG.stream().filter(c -> usable.contains(c) && positive(given.get(c))).toList();
		return chosen.isEmpty() ? defaults : chosen;
	}

	/** True when at least one catalog criterion has a weight above zero. Otherwise the default three count equally. */
	private static boolean weightsGiven(Map<String, BigDecimal> given) {
		return weightsGiven(given, CATALOG);
	}

	private static boolean weightsGiven(Map<String, BigDecimal> given, List<String> usable) {
		return given != null && CATALOG.stream().anyMatch(c -> usable.contains(c) && positive(given.get(c)));
	}

	private static boolean positive(BigDecimal w) {
		return w != null && w.signum() > 0;
	}

	private record Evaluated(String name, Metrics metrics, Set<String> conflictTypes) {
		BigDecimal raw(String criterion) {
			return switch (criterion) {
				case TIME_BALANCE -> metrics.timeBalance();
				case MONTHLY_BALANCE -> metrics.monthlyBalance();
				case RESERVE_GAP -> metrics.reserveGap();
				case AVAILABLE_HOURS -> metrics.available();
				case REQUIRED_HOURS -> metrics.required();
				case MONTHLY_INFLOW -> metrics.monthlyInflow();
				case MONTHLY_OUTFLOW -> metrics.monthlyOutflow();
				default -> BigDecimal.valueOf(metrics.conflictCount());
			};
		}
	}

	public static DecisionComparison compare(SimulationModel base, List<Scenario> alternatives, Map<String, BigDecimal> userWeights,
			LocalDate today) {
		return compare(KnownModel.full(base), alternatives, userWeights, today);
	}

	public static DecisionComparison compare(KnownModel known, List<Scenario> alternatives, Map<String, BigDecimal> userWeights,
			LocalDate today) {
		SimulationModel base = known.model();
		List<Evaluated> all = new ArrayList<>();
		List<String> warnings = new ArrayList<>();
		List<ConflictResponse> baseConflicts = SimulationEngine.conflicts(base, known.knowledge(), today);
		all.add(new Evaluated(BASELINE_NAME, SimulationEngine.metrics(base, known.knowledge(), baseConflicts.size()), types(baseConflicts)));
		for (Scenario s : alternatives) {
			ChangeApplier.AppliedKnown applied = ChangeApplier.applyKnown(known, s.changes(), today);
			List<ConflictResponse> conflicts = SimulationEngine.conflicts(applied.known().model(), applied.known().knowledge(), today);
			all.add(new Evaluated(s.name(), SimulationEngine.metrics(applied.known().model(), applied.known().knowledge(), conflicts.size()), types(conflicts)));
			applied.warnings().forEach(w -> warnings.add(s.name() + ": " + w));
		}
		if (alternatives.isEmpty()) {
			warnings.add("Only the current plan was evaluated. Add at least one alternative to compare.");
		}
		// A criterion can only be compared when its figure exists for every alternative and for the current plan.
		List<String> usable = CATALOG.stream().filter(c -> all.stream().allMatch(e -> e.raw(c) != null)).toList();
		if (userWeights != null) {
			for (String c : CATALOG) {
				if (positive(userWeights.get(c)) && !usable.contains(c)) {
					warnings.add("The criterion " + c + " was left out: its figure is unknown for at least one alternative, and an unknown figure is not compared as if it were zero.");
				}
			}
		}
		if (!usable.contains(TIME_BALANCE) || !usable.contains(MONTHLY_BALANCE)) {
			warnings.add("Only the criteria that can be calculated were compared (" + String.join(", ", activeCriteria(userWeights, usable))
					+ "). The comparison is limited to what is known.");
		}
		boolean defaulted = !weightsGiven(userWeights, usable);
		Map<String, BigDecimal> weights = normalizeWeights(userWeights, usable);
		List<String> active = new ArrayList<>(weights.keySet());

		Map<String, List<BigDecimal>> normalized = new LinkedHashMap<>();
		for (String criterion : active) {
			normalized.put(criterion, normalize(all, criterion));
		}
		List<BigDecimal> totals = totals(normalized, weights, all.size());

		List<Integer> order = rankOrder(all, totals);
		List<AlternativeScore> ranking = new ArrayList<>();
		for (int position = 0; position < order.size(); position++) {
			int i = order.get(position);
			Evaluated e = all.get(i);
			List<CriterionScore> parts = new ArrayList<>();
			for (String criterion : active) {
				BigDecimal norm = normalized.get(criterion).get(i);
				parts.add(new CriterionScore(criterion, e.raw(criterion), norm, weights.get(criterion),
						norm.multiply(weights.get(criterion)).setScale(4, RoundingMode.HALF_UP)));
			}
			Set<String> baseTypes = all.get(0).conflictTypes();
			ranking.add(new AlternativeScore(e.name(), totals.get(i), position + 1, parts, e.metrics(),
					e.conflictTypes().stream().filter(t -> !baseTypes.contains(t)).toList(),
					baseTypes.stream().filter(t -> !e.conflictTypes().contains(t)).toList()));
		}

		Map<String, String> best = new LinkedHashMap<>();
		for (String criterion : active) {
			int bestIndex = 0;
			for (int i = 1; i < all.size(); i++) {
				int cmp = all.get(i).raw(criterion).compareTo(all.get(bestIndex).raw(criterion));
				if (lowerIsBetter(criterion) ? cmp < 0 : cmp > 0) {
					bestIndex = i;
				}
			}
			best.put(criterion, all.get(bestIndex).name());
		}

		String top = ranking.get(0).name();
		int topIndex = 0;
		for (int i = 0; i < all.size(); i++) {
			if (all.get(i).name().equals(top)) {
				topIndex = i;
			}
		}
		List<String> flips = new ArrayList<>();
		for (String criterion : active) {
			for (int factor : new int[] {0, 2}) {
				if (factor == 0 && active.size() == 1) {
					continue; // ignoring the only criterion leaves nothing to rank by
				}
				Map<String, BigDecimal> alt = new LinkedHashMap<>(weights);
				alt.put(criterion, weights.get(criterion).multiply(BigDecimal.valueOf(factor)));
				Map<String, BigDecimal> renormalized = normalizeWeights(alt, usable);
				List<BigDecimal> t = totals(normalized, renormalized, all.size());
				int winnerIndex = rankOrder(all, t).get(0);
				String winner = all.get(winnerIndex).name();
				// A tie is not a flip: only report when another alternative scores strictly higher than the top one.
				if (!winner.equals(top) && t.get(winnerIndex).compareTo(t.get(topIndex)) > 0) {
					flips.add(factor == 0
							? "If " + criterion + " were ignored, \"" + winner + "\" would score highest instead of \"" + top + "\"."
							: "If " + criterion + " counted twice as much, \"" + winner + "\" would score highest instead of \"" + top + "\".");
				}
			}
		}

		List<String> assumptions = new ArrayList<>();
		assumptions.add(defaulted
				? "No weights were given, so the three criteria (time balance, monthly balance, conflicts) count equally."
				: "Weights supplied by you were normalized to sum to 1. Criteria used: " + String.join(", ", active)
						+ ". A criterion you gave no weight does not count.");
		assumptions.add("Each criterion is scaled 0 to 1 across the alternatives (best = 1). A criterion on which all alternatives are equal gives them all the same value.");
		assumptions.add("The score is a decision aid: it shows trade-offs under these weights and criteria; it does not decide for you.");
		return new DecisionComparison(SimulationEngine.VERSION, ranking, top, best, tradeOffs(all, order, active), flips.isEmpty(), flips,
				weights, assumptions, warnings);
	}

	/**
	 * Weights of the criteria that count (see {@link #activeCriteria}), non-negative, summing to exactly 1 at scale 4.
	 * Equal weights on the default three when none are given or all are zero.
	 */
	static Map<String, BigDecimal> normalizeWeights(Map<String, BigDecimal> given) {
		return normalizeWeights(given, CATALOG);
	}

	static Map<String, BigDecimal> normalizeWeights(Map<String, BigDecimal> given, List<String> usable) {
		List<String> active = activeCriteria(given, usable);
		boolean useEqual = !weightsGiven(given, usable);
		BigDecimal sum = BigDecimal.ZERO;
		for (String c : active) {
			if (!useEqual && positive(given.get(c))) {
				sum = sum.add(given.get(c));
			}
		}
		Map<String, BigDecimal> out = new LinkedHashMap<>();
		BigDecimal assigned = BigDecimal.ZERO;
		for (int i = 0; i < active.size(); i++) {
			String c = active.get(i);
			BigDecimal w;
			if (i == active.size() - 1) {
				w = ONE.subtract(assigned);
			}
			else if (useEqual) {
				w = BigDecimal.ONE.divide(BigDecimal.valueOf(active.size()), 4, RoundingMode.HALF_UP);
			}
			else {
				w = given.get(c).divide(sum, 4, RoundingMode.HALF_UP);
			}
			assigned = assigned.add(w);
			out.put(c, w.setScale(4, RoundingMode.HALF_UP));
		}
		return out;
	}

	private static List<BigDecimal> normalize(List<Evaluated> all, String criterion) {
		BigDecimal min = all.get(0).raw(criterion);
		BigDecimal max = min;
		for (Evaluated e : all) {
			min = min.min(e.raw(criterion));
			max = max.max(e.raw(criterion));
		}
		List<BigDecimal> out = new ArrayList<>();
		BigDecimal span = max.subtract(min);
		for (Evaluated e : all) {
			if (span.signum() == 0) {
				out.add(ONE);
			}
			else if (lowerIsBetter(criterion)) {
				out.add(max.subtract(e.raw(criterion)).divide(span, 4, RoundingMode.HALF_UP));
			}
			else {
				out.add(e.raw(criterion).subtract(min).divide(span, 4, RoundingMode.HALF_UP));
			}
		}
		return out;
	}

	private static List<BigDecimal> totals(Map<String, List<BigDecimal>> normalized, Map<String, BigDecimal> weights, int n) {
		List<BigDecimal> totals = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			BigDecimal total = BigDecimal.ZERO;
			for (String c : weights.keySet()) {
				total = total.add(normalized.get(c).get(i).multiply(weights.get(c)));
			}
			totals.add(total.setScale(4, RoundingMode.HALF_UP));
		}
		return totals;
	}

	/** Highest score first; ties go to fewer conflicts, then the name, so the order is always the same. */
	private static List<Integer> rankOrder(List<Evaluated> all, List<BigDecimal> totals) {
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < all.size(); i++) {
			order.add(i);
		}
		order.sort(Comparator.<Integer, BigDecimal>comparing(totals::get).reversed()
				.thenComparing(i -> all.get(i).metrics().conflictCount())
				.thenComparing(i -> all.get(i).name()));
		return order;
	}

	private static List<String> tradeOffs(List<Evaluated> all, List<Integer> order, List<String> active) {
		List<String> out = new ArrayList<>();
		Evaluated winner = all.get(order.get(0));
		for (int k = 1; k < order.size() && out.size() < 6; k++) {
			Evaluated other = all.get(order.get(k));
			List<String> better = new ArrayList<>();
			List<String> worse = new ArrayList<>();
			for (String c : active) {
				int cmp = other.raw(c).compareTo(winner.raw(c));
				if (cmp == 0) {
					continue;
				}
				boolean otherBetter = lowerIsBetter(c) ? cmp < 0 : cmp > 0;
				String text = c + " " + other.raw(c).stripTrailingZeros().toPlainString() + " vs " + winner.raw(c).stripTrailingZeros().toPlainString();
				(otherBetter ? better : worse).add(text);
			}
			if (!better.isEmpty()) {
				out.add("\"" + other.name() + "\" is better than \"" + winner.name() + "\" on " + String.join(", ", better)
						+ (worse.isEmpty() ? "." : " but worse on " + String.join(", ", worse) + "."));
			}
		}
		return out;
	}

	private static Set<String> types(List<ConflictResponse> conflicts) {
		Set<String> set = new LinkedHashSet<>();
		conflicts.forEach(c -> set.add(c.type()));
		return set;
	}
}
