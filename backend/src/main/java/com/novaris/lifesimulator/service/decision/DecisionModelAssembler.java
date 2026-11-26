package com.novaris.lifesimulator.service.decision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.novaris.lifesimulator.service.decision.SheetData.Item;
import com.novaris.lifesimulator.service.decision.SheetData.Value;
import com.novaris.lifesimulator.service.simulation.Change;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;
import com.novaris.lifesimulator.service.simulation.InputKnowledge;
import com.novaris.lifesimulator.service.simulation.KnownModel;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;
import com.novaris.lifesimulator.service.simulation.SimulationModel.RiskFactor;

/**
 * Turns a decision sheet into exactly what the deterministic engine takes: a {@link SimulationModel}, what is known about
 * it, and the alternatives as typed {@link Change}s. This is the only place where the conversation-derived record meets
 * the engine, and it is pure: no database, no clock (today is a parameter), no model.
 *
 * <p>Rules that keep "unknown" from becoming "zero":
 * <ul>
 * <li>A scalar (capacity, income, expenses, savings target) is known only when the sheet holds a KNOWN value for it.
 * An explicit zero is known. UNKNOWN and absent are not.</li>
 * <li>NOT_APPLICABLE on a number means the user said it does not apply, so it contributes nothing and counts as known 0.</li>
 * <li>A goal or commitment keeps only the hours and cost it has; the rest are reported as unknown to the engine.</li>
 * <li>Alternatives become changes only from figures the user stated; an alternative with no figure is listed, not simulated.</li>
 * </ul>
 */
public final class DecisionModelAssembler {

	/** Everything the engine needs, plus what the plan builder and the user are told about it. */
	public record Assembled(KnownModel known, List<Scenario> scenarios, Integer horizonMonths, BigDecimal openingBalance,
			List<String> notes, List<String> alternativesWithoutFigures, BigDecimal savingsTarget, BigDecimal savingsStart) {

		public Assembled(KnownModel known, List<Scenario> scenarios, Integer horizonMonths, BigDecimal openingBalance, List<String> notes,
				List<String> alternativesWithoutFigures) {
			this(known, scenarios, horizonMonths, openingBalance, notes, alternativesWithoutFigures, null, null);
		}

		/** The fingerprint of what the engine runs on, used to tell whether a stored analysis is outdated. */
		public String fingerprint() {
			return com.novaris.lifesimulator.service.simulation.ModelFingerprint.of(known, scenarios, horizonMonths, openingBalance, savingsTarget);
		}
	}

	private DecisionModelAssembler() {
	}

	public static Assembled assemble(SheetData sheet, DomainConfiguration domain, LocalDate today) {
		List<String> notes = new ArrayList<>();
		BigDecimal capacity = number(sheet.scalar("WEEKLY_CAPACITY_HOURS"));
		BigDecimal inflow = number(sheet.scalar("MONTHLY_INFLOW"));
		BigDecimal outflow = number(sheet.scalar("MONTHLY_OUTFLOW"));
		BigDecimal reserve = number(sheet.scalar("RESERVE_TARGET"));
		BigDecimal opening = sheet.number("OPENING_BALANCE");
		BigDecimal horizon = sheet.number("HORIZON_MONTHS");

		List<Commitment> commitments = new ArrayList<>();
		List<Objective> objectives = new ArrayList<>();
		List<RiskFactor> risks = new ArrayList<>();
		Set<String> hoursUnknown = new LinkedHashSet<>();
		Set<String> costUnknown = new LinkedHashSet<>();
		boolean defaultedPriority = false;

		for (Item item : sheet.items()) {
			switch (item.kind()) {
				case "COMMITMENT" -> {
					BigDecimal hours = number(item.field("HOURS_PER_WEEK"));
					if (hours == null) {
						notes.add("The commitment \"" + item.name() + "\" has no hours yet, so it is not counted.");
					}
					else {
						commitments.add(Commitment.ofWeeklyHours("commitment:" + item.id(), item.name(), hours));
					}
				}
				case "OBJECTIVE" -> {
					String id = "objective:" + item.id();
					BigDecimal hours = number(item.field("HOURS_PER_WEEK"));
					BigDecimal cost = number(item.field("COST"));
					String priority = text(item.field("PRIORITY"));
					String status = text(item.field("STATUS"));
					BigDecimal progress = number(item.field("PROGRESS_PERCENT"));
					Value date = item.field("TARGET_DATE");
					boolean active = status == null || !"COMPLETED".equals(status);
					if (priority == null) {
						defaultedPriority = true;
					}
					if (active && hours == null) {
						hoursUnknown.add(id);
					}
					if (active && cost == null) {
						costUnknown.add(id);
					}
					objectives.add(new Objective(id, item.name(), priority, status, date != null && date.known() ? date.date() : null,
							hours, cost, progress, List.of()));
				}
				case "RISK" -> {
					BigDecimal money = number(item.field("MONTHLY_IMPACT"));
					BigDecimal hours = number(item.field("WEEKLY_HOURS_IMPACT"));
					Value p = item.field("PROBABILITY");
					if (money == null && hours == null) {
						notes.add("The risk \"" + item.name() + "\" has no impact figure yet, so it is listed but not calculated.");
					}
					else {
						risks.add(new RiskFactor("risk:" + item.id(), item.name(), p != null && p.known() ? p.number() : null, money, hours));
					}
				}
				default -> { }
			}
		}
		// Prerequisites: a goal can name another goal of the same sheet.
		List<Objective> linked = new ArrayList<>();
		for (Objective o : objectives) {
			Item source = sheet.items().stream().filter(i -> ("objective:" + i.id()).equals(o.id())).findFirst().orElse(null);
			String dependsOn = source == null ? null : text(source.field("DEPENDS_ON"));
			List<String> deps = new ArrayList<>();
			if (dependsOn != null) {
				Objective prerequisite = objectives.stream().filter(x -> x.name().equalsIgnoreCase(dependsOn) && !x.id().equals(o.id())).findFirst().orElse(null);
				if (prerequisite == null) {
					notes.add("The goal \"" + o.name() + "\" needs \"" + dependsOn + "\" first, but no goal with that name is recorded, so the dependency is not checked.");
				}
				else {
					deps.add(prerequisite.id());
				}
			}
			linked.add(new Objective(o.id(), o.name(), o.priority(), o.status(), o.targetDate(), o.weeklyHours(), o.cost(), o.progressPercent(), deps));
		}
		boolean objectivesPresent = linked.stream().anyMatch(Objective::active);

		InputKnowledge knowledge = new InputKnowledge(capacity != null, inflow != null, outflow != null, reserve != null, objectivesPresent,
				hoursUnknown, costUnknown, List.of());
		if (defaultedPriority) {
			knowledge = knowledge.withAssumption("A goal without a stated priority is treated as MEDIUM.");
		}
		boolean naUsed = sheet.scalars().values().stream().anyMatch(v -> Value.NOT_APPLICABLE.equals(v.state()));
		if (naUsed) {
			knowledge = knowledge.withAssumption("A figure you marked as not applicable counts as 0.");
		}
		String name = sheet.header().objective() == null || sheet.header().objective().isBlank() ? "Your decision" : sheet.header().objective();
		SimulationModel model = new SimulationModel(domain, name, capacity, commitments, linked, inflow, outflow, reserve, risks);

		List<Scenario> scenarios = new ArrayList<>();
		List<String> withoutFigures = new ArrayList<>();
		for (Item item : sheet.items()) {
			if (!"ALTERNATIVE".equals(item.kind())) {
				continue;
			}
			int start = item.number("START_MONTH") == null ? 0 : item.number("START_MONTH").intValue();
			List<Change> changes = new ArrayList<>();
			BigDecimal newInflow = item.number("NEW_MONTHLY_INFLOW");
			BigDecimal newOutflow = item.number("NEW_MONTHLY_OUTFLOW");
			BigDecimal addedHours = item.number("ADDED_WEEKLY_HOURS");
			BigDecimal oneTime = item.number("ONE_TIME_COST");
			if (newInflow != null) {
				changes.add(Change.of(ChangeType.SET_MONTHLY_INFLOW, newInflow).atMonth(start));
			}
			if (newOutflow != null) {
				changes.add(Change.of(ChangeType.SET_MONTHLY_OUTFLOW, newOutflow).atMonth(start));
			}
			if (addedHours != null) {
				changes.add(new Change(ChangeType.ADD_COMMITMENT, null, item.name() + " (weekly time)", addedHours, null, null, null, start));
			}
			if (oneTime != null) {
				changes.add(new Change(ChangeType.ADD_OBJECTIVE, null, item.name() + " (one-time cost)", BigDecimal.ZERO, oneTime, null,
						today.plusMonths(start), start));
			}
			if (changes.isEmpty()) {
				withoutFigures.add(item.name());
			}
			else {
				scenarios.add(new Scenario(item.name(), changes));
			}
		}
		if (!withoutFigures.isEmpty()) {
			notes.add("No figures are recorded yet for: " + String.join(", ", withoutFigures) + ", so " + (withoutFigures.size() == 1 ? "it is" : "they are") + " not simulated.");
		}
		return new Assembled(new KnownModel(model, knowledge), List.copyOf(scenarios), horizon == null ? null : horizon.intValue(), opening,
				List.copyOf(notes), List.copyOf(withoutFigures), number(sheet.scalar("SAVINGS_TARGET")), number(sheet.scalar("OPENING_BALANCE")));
	}

	/** The number of a value: its figure when known, 0 when the user said it does not apply, null when unknown or absent. */
	private static BigDecimal number(Value v) {
		if (v == null) {
			return null;
		}
		if (v.known()) {
			return v.number();
		}
		return Value.NOT_APPLICABLE.equals(v.state()) ? BigDecimal.ZERO : null;
	}

	private static String text(Value v) {
		return v != null && v.known() ? v.text() : null;
	}
}
