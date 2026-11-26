package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.random.RandomGenerator;
import java.util.random.RandomGeneratorFactory;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Margin;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Percentiles;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskItem;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskRegister;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SamplingResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SensitivityRow;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.UncertainInputView;
import com.novaris.lifesimulator.service.PlanningCalculator;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.SimulationModel.RiskFactor;

/**
 * Risk and uncertainty analysis with three clearly separated parts:
 *
 * <ol>
 * <li><b>Sensitivity</b> (exact): move one input by a percentage and report the exact effect. No probability is
 * involved.</li>
 * <li><b>Margins</b> (exact): how far an input can move before the balance turns negative or time runs out.</li>
 * <li><b>Risk register</b> (arithmetic on supplied numbers): expected and worst-case exposure of the risks someone
 * gave a probability for. A risk without a probability is listed, never given one.</li>
 * <li><b>Sampling</b> (optional, estimated): triangular draws from ranges <i>the user supplied</i>, with a seed so a run
 * can be reproduced. Percentiles and probabilities are estimates of those ranges, not forecasts. All arithmetic is
 * {@link BigDecimal}; the random generator only draws integers.</li>
 * </ol>
 */
public final class RiskAnalyzer {

	public static final int MAX_SAMPLES = 5000;
	public static final int DEFAULT_SAMPLES = 1000;
	public static final long DEFAULT_SEED = 42L;
	public static final List<BigDecimal> DEFAULT_PERCENTS = List.of(BigDecimal.TEN, BigDecimal.valueOf(20));

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
	private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
	private static final MathContext MC = new MathContext(24, RoundingMode.HALF_UP);
	private static final Set<String> SAMPLED_DRIVERS = Set.of("MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "CAPACITY", "REQUIRED_HOURS");

	private RiskAnalyzer() {
	}

	/** A user-supplied range for one input: minimum, most likely and maximum value. */
	public record UncertainInput(String driver, BigDecimal min, BigDecimal mode, BigDecimal max) {
		public UncertainInput {
			if (driver == null || !SAMPLED_DRIVERS.contains(driver)) {
				throw new IllegalArgumentException("Uncertain input driver must be one of " + SAMPLED_DRIVERS + ".");
			}
			if (min == null || mode == null || max == null || min.signum() < 0 || min.compareTo(mode) > 0 || mode.compareTo(max) > 0) {
				throw new IllegalArgumentException("A range needs 0 <= min <= most likely <= max.");
			}
		}
	}

	public static RiskResult analyze(SimulationModel base, List<BigDecimal> percents, List<UncertainInput> ranges, int samples,
			Long seed, LocalDate today) {
		return analyze(KnownModel.full(base), percents, ranges, samples, seed, today);
	}

	public static RiskResult analyze(KnownModel known, List<BigDecimal> percents, List<UncertainInput> ranges, int samples,
			Long seed, LocalDate today) {
		SimulationModel base = known.model();
		InputKnowledge k = known.knowledge();
		List<BigDecimal> steps = percents == null || percents.isEmpty() ? DEFAULT_PERCENTS : percents;
		List<ConflictResponse> baseConflicts = SimulationEngine.conflicts(base, k, today);
		boolean timeKnown = k.capacity() && k.objectivesPresent();
		BigDecimal baseBalance = k.balance() ? base.monthlyBalance() : null;
		BigDecimal baseTime = timeKnown ? PlanningCalculator.weeklyTimeBalance(base.availableHours(), base.requiredHours()) : null;
		Set<String> baseTypes = types(baseConflicts);
		List<String> notCalculated = new ArrayList<>();

		List<SensitivityRow> rows = new ArrayList<>();
		Map<String, BigDecimal> moneyImpact = new LinkedHashMap<>();
		Map<String, BigDecimal> timeImpact = new LinkedHashMap<>();
		BigDecimal largest = steps.stream().max(Comparator.naturalOrder()).orElse(BigDecimal.TEN);
		for (String driver : List.of("INFLOW", "OUTFLOW", "CAPACITY", "REQUIRED_HOURS", "OBJECTIVE_COSTS")) {
			String need = missingFor(driver, k);
			if (need != null) {
				notCalculated.add("Sensitivity to " + driver.toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + " was not calculated: " + need);
				continue;
			}
			for (BigDecimal percent : steps) {
				for (boolean unfavorable : new boolean[] {true, false}) {
					Change change = changeFor(driver, percent, unfavorable);
					KnownModel movedKnown = ChangeApplier.applyKnown(known, List.of(change), today).known();
					SimulationModel moved = movedKnown.model();
					List<ConflictResponse> conflicts = SimulationEngine.conflicts(moved, k, today);
					BigDecimal balanceDelta = baseBalance == null ? BigDecimal.ZERO.setScale(2)
							: PlanningCalculator.scale2(moved.monthlyBalance().subtract(baseBalance));
					BigDecimal timeDelta = baseTime == null ? BigDecimal.ZERO.setScale(2) : PlanningCalculator.scale2(PlanningCalculator
							.weeklyTimeBalance(moved.availableHours(), moved.requiredHours()).subtract(baseTime));
					List<String> added = types(conflicts).stream().filter(t -> !baseTypes.contains(t)).toList();
					rows.add(new SensitivityRow(driver, percent, unfavorable ? "UNFAVORABLE" : "FAVORABLE", balanceDelta, timeDelta,
							conflicts.size() - baseConflicts.size(), added));
					if (unfavorable && percent.compareTo(largest) == 0) {
						moneyImpact.put(driver, balanceDelta.abs());
						timeImpact.put(driver, timeDelta.abs());
					}
				}
			}
		}

		List<Margin> margins = margins(base, k, baseBalance, baseTime, notCalculated);
		RiskRegister register = register(base, baseBalance, baseTime);
		SamplingResult sampling = ranges == null || ranges.isEmpty() ? null : sample(known, ranges, samples, seed, notCalculated);

		List<String> assumptions = new ArrayList<>();
		assumptions.add("Sensitivity moves one input at a time by the stated percentage and recalculates exactly; it says what would happen, not how likely it is.");
		assumptions.add(register == null
				? "No risk factors are recorded, so no exposure is calculated. Add risks with a probability to get one."
				: "Exposure uses only the probabilities that were supplied. Risks without a probability are listed but not weighted.");
		if (sampling != null) {
			assumptions.add("Sampling draws from the ranges you supplied (triangular distribution, " + sampling.samples() + " draws, seed "
					+ sampling.seed() + "). The percentiles and probabilities describe those ranges only; they are estimates, not forecasts.");
		}
		List<String> warnings = new ArrayList<>(notCalculated);
		if (base.isEmpty()) {
			warnings.add(k.complete() ? "There is no data yet, so nothing can be at risk." : "Nothing is recorded yet, so no risk can be assessed.");
		}
		return new RiskResult(SimulationEngine.VERSION, rows, rank(moneyImpact), rank(timeImpact), margins, register, sampling,
				assumptions, warnings);
	}

	private static Change changeFor(String driver, BigDecimal percent, boolean unfavorable) {
		BigDecimal p = unfavorable ? percent : percent.negate();
		return switch (driver) {
			case "INFLOW" -> Change.of(ChangeType.SCALE_INFLOW_PERCENT, p.negate());
			case "OUTFLOW" -> Change.of(ChangeType.SCALE_OUTFLOW_PERCENT, p);
			case "CAPACITY" -> Change.of(ChangeType.SCALE_CAPACITY_PERCENT, p.negate());
			case "REQUIRED_HOURS" -> Change.of(ChangeType.SCALE_OBJECTIVE_HOURS_PERCENT, p);
			default -> Change.of(ChangeType.SCALE_OBJECTIVE_COSTS_PERCENT, p);
		};
	}

	private static List<String> rank(Map<String, BigDecimal> impact) {
		return impact.entrySet().stream().filter(e -> e.getValue().signum() > 0)
				.sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
				.map(Map.Entry::getKey).toList();
	}

	private static Set<String> types(List<ConflictResponse> conflicts) {
		Set<String> set = new LinkedHashSet<>();
		conflicts.forEach(c -> set.add(c.type()));
		return set;
	}

	/* ---------- margins ---------- */

	private static List<Margin> margins(SimulationModel m, InputKnowledge k, BigDecimal balance, BigDecimal timeBalance, List<String> notCalculated) {
		List<Margin> list = new ArrayList<>();
		if (balance != null) {
			BigDecimal gapToReserve = balance.subtract(m.reserveTarget());
			list.add(new Margin("INFLOW_DROP_BEFORE_NEGATIVE_BALANCE", m.domain().inflow() + " can fall by this much before the monthly balance turns negative",
					percentOf(balance, m.monthlyInflow()), "percent"));
			list.add(new Margin("INFLOW_DROP_BEFORE_RESERVE_MISSED", m.domain().inflow() + " can fall by this much before the " + m.domain().reserve() + " is missed",
					percentOf(gapToReserve, m.monthlyInflow()), "percent"));
			list.add(new Margin("OUTFLOW_RISE_BEFORE_NEGATIVE_BALANCE", m.domain().outflow() + " can rise by this much before the monthly balance turns negative",
					percentOf(balance, m.monthlyOutflow()), "percent"));
		}
		else {
			notCalculated.add("The money margins were not calculated: they need both the monthly " + m.domain().inflow() + " and the monthly " + m.domain().outflow() + ".");
		}
		if (timeBalance != null) {
			list.add(new Margin("CAPACITY_LOSS_BEFORE_TIME_DEFICIT", "Weekly capacity can fall by this many hours before the plan runs out of time",
					timeBalance.signum() > 0 ? timeBalance : BigDecimal.ZERO.setScale(2), "hours per week"));
			list.add(new Margin("EFFORT_GROWTH_BEFORE_TIME_DEFICIT", "The hours the " + m.domain().objectives() + " need can grow by this much before time runs out",
					percentOf(timeBalance, m.requiredHours()), "percent"));
		}
		else {
			notCalculated.add("The time margins were not calculated: they need the weekly capacity and at least one active " + singular(m.domain().objectives()) + ".");
		}
		return list;
	}

	/** What a sensitivity driver needs that is not known, or null when it can be calculated. */
	private static String missingFor(String driver, InputKnowledge k) {
		return switch (driver) {
			case "INFLOW", "OUTFLOW" -> k.balance() ? null : "it needs both the monthly income and the monthly expenses.";
			case "CAPACITY", "REQUIRED_HOURS" -> k.capacity() && k.objectivesPresent() ? null : "it needs the weekly capacity and at least one active goal or objective.";
			default -> k.balance() && k.objectivesPresent() ? null : "it needs the monthly balance and at least one active goal or objective.";
		};
	}

	private static String singular(String plural) {
		return plural.endsWith("s") ? plural.substring(0, plural.length() - 1) : plural;
	}

	/** {@code part / whole * 100}, floored at 0 when the part is not positive, null when the whole is 0. */
	private static BigDecimal percentOf(BigDecimal part, BigDecimal whole) {
		if (whole == null || whole.signum() <= 0) {
			return null;
		}
		if (part.signum() <= 0) {
			return BigDecimal.ZERO.setScale(2);
		}
		return part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_UP);
	}

	/* ---------- risk register ---------- */

	private static RiskRegister register(SimulationModel m, BigDecimal baseBalance, BigDecimal baseTime) {
		if (m.risks().isEmpty()) {
			return null;
		}
		List<RiskItem> items = new ArrayList<>();
		BigDecimal expectedMoney = BigDecimal.ZERO;
		BigDecimal expectedHours = BigDecimal.ZERO;
		BigDecimal worstMoney = BigDecimal.ZERO;
		BigDecimal worstHours = BigDecimal.ZERO;
		boolean complete = true;
		for (RiskFactor r : m.risks()) {
			worstMoney = worstMoney.add(r.monthlyImpact());
			worstHours = worstHours.add(r.weeklyHoursImpact());
			if (r.probability() == null) {
				complete = false;
				items.add(new RiskItem(r.id(), r.name(), null, r.monthlyImpact(), r.weeklyHoursImpact(), null, null,
						"No probability was provided, so this risk is not weighted."));
				continue;
			}
			BigDecimal em = PlanningCalculator.scale2(r.probability().multiply(r.monthlyImpact()));
			BigDecimal eh = PlanningCalculator.scale2(r.probability().multiply(r.weeklyHoursImpact()));
			expectedMoney = expectedMoney.add(em);
			expectedHours = expectedHours.add(eh);
			items.add(new RiskItem(r.id(), r.name(), r.probability(), r.monthlyImpact(), r.weeklyHoursImpact(), em, eh, ""));
		}
		return new RiskRegister(items, baseBalance == null ? null : PlanningCalculator.scale2(baseBalance.subtract(expectedMoney)),
				baseBalance == null ? null : PlanningCalculator.scale2(baseBalance.subtract(worstMoney)),
				baseTime == null ? null : PlanningCalculator.scale2(baseTime.subtract(expectedHours)),
				baseTime == null ? null : PlanningCalculator.scale2(baseTime.subtract(worstHours)), complete);
	}

	/* ---------- sampling ---------- */

	private static SamplingResult sample(KnownModel known, List<UncertainInput> ranges, int requestedSamples, Long requestedSeed,
			List<String> notCalculated) {
		SimulationModel m = known.model();
		InputKnowledge k = known.knowledge();
		int n = Math.max(1, Math.min(MAX_SAMPLES, requestedSamples <= 0 ? DEFAULT_SAMPLES : requestedSamples));
		long seed = requestedSeed == null ? DEFAULT_SEED : requestedSeed;
		RandomGenerator rng = RandomGeneratorFactory.of("L64X128MixRandom").create(seed);
		Map<String, UncertainInput> byDriver = new LinkedHashMap<>();
		ranges.forEach(r -> byDriver.put(r.driver(), r));
		boolean balanceSampled = (k.inflow() || byDriver.containsKey("MONTHLY_INFLOW")) && (k.outflow() || byDriver.containsKey("MONTHLY_OUTFLOW"));
		boolean timeSampled = (k.capacity() || byDriver.containsKey("CAPACITY")) && (k.objectivesPresent() || byDriver.containsKey("REQUIRED_HOURS"));
		if (!balanceSampled) {
			notCalculated.add("The sampled monthly balance was not calculated: it needs the monthly income and the monthly expenses, each either known or given as a range.");
		}
		if (!timeSampled) {
			notCalculated.add("The sampled time balance was not calculated: it needs the weekly capacity and the hours of the goals, each either known or given as a range.");
		}

		BigDecimal committed = m.committedHours();
		List<BigDecimal> balances = new ArrayList<>(n);
		List<BigDecimal> times = new ArrayList<>(n);
		int belowReserve = 0;
		int deficits = 0;
		for (int i = 0; i < n; i++) {
			BigDecimal inflow = byDriver.containsKey("MONTHLY_INFLOW") ? draw(rng, byDriver.get("MONTHLY_INFLOW")) : m.monthlyInflow();
			BigDecimal outflow = byDriver.containsKey("MONTHLY_OUTFLOW") ? draw(rng, byDriver.get("MONTHLY_OUTFLOW")) : m.monthlyOutflow();
			BigDecimal capacity = byDriver.containsKey("CAPACITY") ? draw(rng, byDriver.get("CAPACITY")) : m.capacity();
			BigDecimal required = byDriver.containsKey("REQUIRED_HOURS") ? draw(rng, byDriver.get("REQUIRED_HOURS")) : m.requiredHours();
			BigDecimal balance = PlanningCalculator.monthlyBalance(inflow, outflow);
			BigDecimal available = PlanningCalculator.availableWeeklyHours(capacity, committed);
			if (balanceSampled) {
				balances.add(balance);
				if (PlanningCalculator.isBudgetConstraint(balance, m.reserveTarget())) {
					belowReserve++;
				}
			}
			if (timeSampled) {
				times.add(PlanningCalculator.weeklyTimeBalance(available, required));
				if (PlanningCalculator.isTimeDeficit(available, required)) {
					deficits++;
				}
			}
		}
		return new SamplingResult(n, seed, "Triangular draws from user-supplied ranges, seeded L64X128MixRandom",
				byDriver.values().stream().map(r -> new UncertainInputView(r.driver(), r.min(), r.mode(), r.max())).toList(),
				balanceSampled ? percentiles(balances) : null, timeSampled ? percentiles(times) : null,
				balanceSampled ? BigDecimal.valueOf(belowReserve).divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP) : null,
				timeSampled ? BigDecimal.valueOf(deficits).divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP) : null);
	}

	/** Inverse-CDF draw from a triangular distribution; the generator supplies an integer in 1..999999 only. */
	static BigDecimal draw(RandomGenerator rng, UncertainInput in) {
		BigDecimal span = in.max().subtract(in.min());
		if (span.signum() == 0) {
			return PlanningCalculator.scale2(in.min());
		}
		BigDecimal u = BigDecimal.valueOf(rng.nextLong(1, 1_000_000)).divide(MILLION, MC);
		BigDecimal fc = in.mode().subtract(in.min()).divide(span, MC);
		BigDecimal x;
		if (u.compareTo(fc) < 0) {
			x = in.min().add(sqrt(u.multiply(span).multiply(in.mode().subtract(in.min()))));
		}
		else {
			x = in.max().subtract(sqrt(BigDecimal.ONE.subtract(u).multiply(span).multiply(in.max().subtract(in.mode()))));
		}
		return PlanningCalculator.scale2(x);
	}

	private static BigDecimal sqrt(BigDecimal value) {
		return value.signum() <= 0 ? BigDecimal.ZERO : value.sqrt(MC);
	}

	/** Nearest-rank percentiles. */
	static Percentiles percentiles(List<BigDecimal> values) {
		List<BigDecimal> sorted = values.stream().sorted().toList();
		return new Percentiles(rank(sorted, 10), rank(sorted, 50), rank(sorted, 90));
	}

	private static BigDecimal rank(List<BigDecimal> sorted, int percent) {
		int index = (percent * sorted.size() + 99) / 100 - 1; // ceil(percent * n / 100) - 1 in integers
		return PlanningCalculator.scale2(sorted.get(Math.max(0, Math.min(sorted.size() - 1, index))));
	}
}
