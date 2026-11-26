package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.PrioritizationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RankedObjective;
import com.novaris.lifesimulator.service.PlanningCalculator;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * Goal optimization and prioritization with an explicit, inspectable rule set.
 *
 * <p><b>Score</b> of an active objective = {@code 10 x priorityWeight + 5 x urgency + progress / 20}, where the
 * priority weight is HIGH 3, MEDIUM 2, LOW 1, urgency is 4 (deadline passed), 3 (within 30 days), 2 (within 90 days), 1
 * (within a year) or 0 (later or no date), and progress is the percentage done (0 to 100, so at most 5 points).
 *
 * <p><b>Selection</b> maximizes the total score of the objectives pursued now, subject to three hard limits: their
 * weekly hours fit into the available weekly hours, their one-time costs fit into the funding limit, and every active
 * prerequisite of a selected objective is selected too. With up to {@value #EXACT_LIMIT} active objectives every
 * combination is checked (exact optimum); above that a greedy pass by score is used and labelled as such. Ties prefer
 * fewer hours, then lower cost, then a stable order, so the same input always gives the same plan.
 *
 * <p>This is a recommendation: nothing is changed in the user's data.
 */
public final class GoalPrioritizer {

	public static final int EXACT_LIMIT = 14;
	private static final int DEFAULT_FUNDING_MONTHS = 12;
	private static final BigDecimal TWENTY = BigDecimal.valueOf(20);

	private GoalPrioritizer() {
	}

	public static PrioritizationResult prioritize(SimulationModel m, BigDecimal fundingLimit, LocalDate today) {
		return prioritize(KnownModel.full(m), fundingLimit, today);
	}

	/** Larger than any real hours or cost, so "no limit is known" never excludes an objective. */
	private static final BigDecimal UNBOUNDED = new BigDecimal("1000000000000000");

	public static PrioritizationResult prioritize(KnownModel known, BigDecimal fundingLimit, LocalDate today) {
		SimulationModel m = known.model();
		InputKnowledge k = known.knowledge();
		List<Objective> active = m.objectives().stream().filter(Objective::active)
				.sorted(Comparator.comparing((Objective o) -> score(o, today)).reversed().thenComparing(Objective::name).thenComparing(Objective::id))
				.toList();
		boolean hoursKnown = k.capacity();
		boolean givenLimit = fundingLimit != null;
		boolean fundingKnown = givenLimit || k.balance();
		BigDecimal available = hoursKnown ? m.availableHours() : null;
		BigDecimal limit = !fundingKnown ? null : PlanningCalculator.scale2(givenLimit ? fundingLimit
				: m.monthlyBalance().max(BigDecimal.ZERO).multiply(BigDecimal.valueOf(DEFAULT_FUNDING_MONTHS)));
		String basis = givenLimit ? "Funding limit provided by you."
				: !fundingKnown ? "No funding limit applies: none was given and the monthly balance is not known, so costs were not compared with any limit."
				: "Assumed: " + DEFAULT_FUNDING_MONTHS + " months of the current positive monthly balance (" + PlanningCalculator.formatMoney(m.monthlyBalance().max(BigDecimal.ZERO)) + " x " + DEFAULT_FUNDING_MONTHS + "). Give a funding limit to replace this assumption.";
		boolean selecting = hoursKnown || fundingKnown;
		BigDecimal searchHours = hoursKnown ? available : UNBOUNDED;
		BigDecimal searchLimit = fundingKnown ? limit : UNBOUNDED;

		int n = active.size();
		boolean exact = n <= EXACT_LIMIT;
		boolean[] chosen = !selecting ? new boolean[n] : exact ? exactSearch(active, searchHours, searchLimit, today) : greedy(active, searchHours, searchLimit, today);

		Map<String, Integer> index = new HashMap<>();
		for (int i = 0; i < n; i++) {
			index.put(active.get(i).id(), i);
		}
		BigDecimal selectedHours = BigDecimal.ZERO;
		BigDecimal selectedCost = BigDecimal.ZERO;
		BigDecimal selectedScore = BigDecimal.ZERO;
		for (int i = 0; i < n; i++) {
			if (chosen[i]) {
				selectedHours = selectedHours.add(active.get(i).weeklyHours());
				selectedCost = selectedCost.add(active.get(i).cost());
				selectedScore = selectedScore.add(score(active.get(i), today));
			}
		}
		selectedHours = PlanningCalculator.scale2(selectedHours);
		selectedCost = PlanningCalculator.scale2(selectedCost);
		BigDecimal remainingHours = hoursKnown ? PlanningCalculator.scale2(available.subtract(selectedHours)) : null;
		BigDecimal remainingCost = fundingKnown ? PlanningCalculator.scale2(limit.subtract(selectedCost)) : null;

		List<RankedObjective> ranked = new ArrayList<>();
		List<RankedObjective> deferred = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Objective o = active.get(i);
			BigDecimal s = score(o, today);
			if (!selecting) {
				ranked.add(row(o, s, "RANKED", "Ordered by score only: neither the weekly capacity nor a funding limit is known, so nothing could be selected against a limit."));
				continue;
			}
			if (chosen[i]) {
				ranked.add(row(o, s, "PURSUE_NOW", "Fits within " + (hoursKnown ? "the available " + PlanningCalculator.formatHours(available) + " h/week" : "the time limit (none is known)")
						+ (fundingKnown ? " and the funding limit" : "") + "; score " + s + "."));
				continue;
			}
			String blocker = o.dependsOn().stream().map(index::get).filter(j -> j != null && !chosen[j])
					.map(j -> active.get(j).name()).findFirst().orElse(null);
			if (blocker != null) {
				deferred.add(row(o, s, "BLOCKED", "Waits for \"" + blocker + "\", which is not part of the plan."));
			}
			else if (hoursKnown && o.weeklyHours().compareTo(available) > 0) {
				deferred.add(row(o, s, "DEFER", "Needs " + PlanningCalculator.formatHours(o.weeklyHours()) + " h/week, more than the "
						+ PlanningCalculator.formatHours(available) + " h/week available in total."));
			}
			else if (fundingKnown && o.cost().compareTo(limit) > 0) {
				deferred.add(row(o, s, "DEFER", "Costs " + PlanningCalculator.formatMoney(o.cost()) + ", more than the funding limit of "
						+ PlanningCalculator.formatMoney(limit) + "."));
			}
			else {
				deferred.add(row(o, s, "DEFER", "Does not fit together with the higher-value selection: needs "
						+ PlanningCalculator.formatHours(o.weeklyHours()) + " h/week and " + PlanningCalculator.formatMoney(o.cost())
						+ (remainingHours == null ? "" : ", but only " + PlanningCalculator.formatHours(remainingHours.max(BigDecimal.ZERO)) + " h/week")
						+ (remainingCost == null ? "" : (remainingHours == null ? ", but only " : " and ") + PlanningCalculator.formatMoney(remainingCost.max(BigDecimal.ZERO)))
						+ (remainingHours == null && remainingCost == null ? "" : " remain") + "."));
			}
		}
		List<RankedObjective> all = new ArrayList<>();
		all.addAll(ranked);
		all.addAll(deferred);
		for (Objective o : m.objectives()) {
			if (!o.active()) {
				all.add(row(o, BigDecimal.ZERO.setScale(2), "COMPLETED", "Already completed."));
			}
		}
		List<RankedObjective> numbered = new ArrayList<>();
		for (int i = 0; i < all.size(); i++) {
			RankedObjective r = all.get(i);
			numbered.add(new RankedObjective(r.id(), r.name(), r.priority(), r.status(), r.targetDate(), r.weeklyHours(), r.cost(),
					r.score(), i + 1, r.decision(), r.reason()));
		}

		List<String> assumptions = new ArrayList<>();
		assumptions.add("Score = 10 x priority weight (HIGH 3, MEDIUM 2, LOW 1) + 5 x urgency (4 passed, 3 within 30 days, 2 within 90, 1 within a year, else 0) + progress/20.");
		assumptions.add(hoursKnown ? "Hours limit: the " + PlanningCalculator.formatHours(available) + " weekly hours left after commitments. " + basis
				: "No weekly capacity is known, so no hours limit was applied. " + basis);
		assumptions.add(!selecting ? "Method: ordering by score only, because no limit is known."
				: exact
				? "Method: every combination of the " + n + " active objectives was checked, so the selection has the highest total score that satisfies all limits."
				: "Method: greedy by score, because more than " + EXACT_LIMIT + " objectives are active. The selection satisfies all limits but may not be the exact optimum.");
		assumptions.add("This is a recommendation. Nothing in your data was changed.");
		if (!k.objectiveHoursUnknown().isEmpty() || !k.objectiveCostUnknown().isEmpty()) {
			assumptions.add("An objective without recorded hours or cost counts as needing 0 of it, so the selection may be more optimistic than reality.");
		}
		List<String> warnings = new ArrayList<>();
		if (hoursKnown && available.signum() == 0 && n > 0) {
			warnings.add("No weekly effort is available after commitments, so nothing can be pursued now.");
		}
		if (n == 0) {
			warnings.add("There are no active objectives to prioritize.");
		}
		return new PrioritizationResult(SimulationEngine.VERSION,
				!selecting ? "SCORE_ORDER_ONLY" : exact ? "EXACT_SEARCH" : "GREEDY_BY_SCORE", available,
				selecting ? selectedHours : null, limit, basis, selecting ? selectedCost : null,
				selecting ? PlanningCalculator.scale2(selectedScore) : null, numbered, assumptions, warnings);
	}

	private static RankedObjective row(Objective o, BigDecimal score, String decision, String reason) {
		return new RankedObjective(o.id(), o.name(), o.priority(), o.status(), o.targetDate(), o.weeklyHours(), o.cost(), score, 0,
				decision, reason);
	}

	/** See the class comment for the formula. */
	static BigDecimal score(Objective o, LocalDate today) {
		int weight = switch (o.priority()) {
			case "HIGH" -> 3;
			case "LOW" -> 1;
			default -> 2;
		};
		int urgency = 0;
		if (o.targetDate() != null) {
			long days = ChronoUnit.DAYS.between(today, o.targetDate());
			urgency = days < 0 ? 4 : days <= 30 ? 3 : days <= 90 ? 2 : days <= 365 ? 1 : 0;
		}
		return PlanningCalculator.scale2(BigDecimal.valueOf(10L * weight + 5L * urgency)
				.add(o.progressPercent().divide(TWENTY, 2, RoundingMode.HALF_UP)));
	}

	private static boolean[] exactSearch(List<Objective> active, BigDecimal available, BigDecimal limit, LocalDate today) {
		int n = active.size();
		Map<String, Integer> index = new HashMap<>();
		for (int i = 0; i < n; i++) {
			index.put(active.get(i).id(), i);
		}
		int[] prerequisites = new int[n]; // bitmask of active prerequisites
		for (int i = 0; i < n; i++) {
			for (String dep : active.get(i).dependsOn()) {
				Integer j = index.get(dep);
				if (j != null) {
					prerequisites[i] |= 1 << j;
				}
			}
		}
		BigDecimal[] scores = new BigDecimal[n];
		for (int i = 0; i < n; i++) {
			scores[i] = score(active.get(i), today);
		}
		long bestMask = 0;
		BigDecimal bestValue = BigDecimal.valueOf(-1);
		BigDecimal bestHours = BigDecimal.ZERO;
		BigDecimal bestCost = BigDecimal.ZERO;
		for (long mask = 0; mask < (1L << n); mask++) {
			BigDecimal hours = BigDecimal.ZERO;
			BigDecimal cost = BigDecimal.ZERO;
			BigDecimal value = BigDecimal.ZERO;
			boolean ok = true;
			for (int i = 0; i < n && ok; i++) {
				if ((mask & (1L << i)) != 0) {
					if ((prerequisites[i] & ~mask) != 0) {
						ok = false;
						break;
					}
					hours = hours.add(active.get(i).weeklyHours());
					cost = cost.add(active.get(i).cost());
					value = value.add(scores[i]);
				}
			}
			if (!ok || hours.compareTo(available) > 0 || cost.compareTo(limit) > 0) {
				continue;
			}
			int cmp = value.compareTo(bestValue);
			if (cmp > 0 || cmp == 0 && (hours.compareTo(bestHours) < 0 || hours.compareTo(bestHours) == 0 && cost.compareTo(bestCost) < 0)) {
				bestMask = mask;
				bestValue = value;
				bestHours = hours;
				bestCost = cost;
			}
		}
		boolean[] chosen = new boolean[n];
		for (int i = 0; i < n; i++) {
			chosen[i] = (bestMask & (1L << i)) != 0;
		}
		return chosen;
	}

	private static boolean[] greedy(List<Objective> active, BigDecimal available, BigDecimal limit, LocalDate today) {
		int n = active.size();
		boolean[] chosen = new boolean[n];
		Map<String, Integer> index = new HashMap<>();
		for (int i = 0; i < n; i++) {
			index.put(active.get(i).id(), i);
		}
		BigDecimal hours = BigDecimal.ZERO;
		BigDecimal cost = BigDecimal.ZERO;
		boolean progress = true;
		Set<Integer> done = new HashSet<>();
		while (progress) {
			progress = false;
			for (int i = 0; i < n; i++) { // active is already sorted by score
				if (chosen[i] || done.contains(i)) {
					continue;
				}
				Objective o = active.get(i);
				boolean depsOk = o.dependsOn().stream().map(index::get).allMatch(j -> j == null || chosen[j]);
				if (!depsOk) {
					continue;
				}
				if (hours.add(o.weeklyHours()).compareTo(available) <= 0 && cost.add(o.cost()).compareTo(limit) <= 0) {
					chosen[i] = true;
					hours = hours.add(o.weeklyHours());
					cost = cost.add(o.cost());
					progress = true;
				}
				else {
					done.add(i);
				}
			}
		}
		return chosen;
	}
}
