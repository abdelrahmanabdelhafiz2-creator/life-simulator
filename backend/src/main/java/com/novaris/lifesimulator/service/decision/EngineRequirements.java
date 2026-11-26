package com.novaris.lifesimulator.service.decision;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.AnalysisReadiness;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.RequiredInput;

/**
 * The input contract of the engine operation a decision needs, checked against the decision input before Analyze now runs.
 *
 * <ul>
 * <li><b>SAVINGS_GOAL</b> (the decision type is SAVINGS_GOAL, or an amount to save is recorded): the savings evaluation
 * needs the amount to save, the months to save it in, the monthly income, the monthly expenses and the savings already
 * held. A value counts when it is KNOWN (an explicit 0 included) or NOT_APPLICABLE (a disclosed 0). Without all five the
 * analysis is refused with the list of what is missing; nothing is ever filled in.</li>
 * <li><b>GENERAL_PARTIAL</b> (every other decision): the engine calculates whatever the recorded figures support and
 * reports the rest as not calculated, so one recorded figure is enough.</li>
 * </ul>
 */
public final class EngineRequirements {

	public static final String SAVINGS_GOAL = "SAVINGS_GOAL";
	public static final String GENERAL_PARTIAL = "GENERAL_PARTIAL";

	private record Need(String key, String why) {
	}

	private static final Map<String, List<Need>> CONTRACTS = Map.of(SAVINGS_GOAL, List.of(
			new Need("SAVINGS_TARGET", "the amount you want to save"),
			new Need("HORIZON_MONTHS", "how many months you want to reach it in"),
			new Need("MONTHLY_INFLOW", "your monthly income, to know what can be put aside"),
			new Need("MONTHLY_OUTFLOW", "your monthly expenses, to know what can be put aside"),
			new Need("OPENING_BALANCE", "what you have saved already, your starting point (0 if nothing)")));

	private EngineRequirements() {
	}

	/** The operation a decision needs: SAVINGS_GOAL when declared or when an amount to save is recorded, else GENERAL_PARTIAL. */
	public static String contractFor(String decisionType, Function<String, String> stateOf) {
		if (SAVINGS_GOAL.equals(decisionType) || "KNOWN".equals(stateOf.apply("SAVINGS_TARGET"))) {
			return SAVINGS_GOAL;
		}
		return GENERAL_PARTIAL;
	}

	/**
	 * @param stateOf          the state of a sheet-level field by key (KNOWN, UNKNOWN, NOT_APPLICABLE or NOT_SUPPLIED)
	 * @param anythingRecorded whether anything at all is recorded (the GENERAL_PARTIAL condition)
	 */
	public static AnalysisReadiness assess(String decisionType, Function<String, String> stateOf, boolean anythingRecorded) {
		String contract = contractFor(decisionType, stateOf);
		List<Need> needs = CONTRACTS.get(contract);
		if (needs == null) {
			return anythingRecorded
					? new AnalysisReadiness(GENERAL_PARTIAL, "READY", true, List.of(), List.of(),
							"Analyze now calculates what the recorded figures support; anything else is reported as not calculated.")
					: new AnalysisReadiness(GENERAL_PARTIAL, "NOTHING_RECORDED", false, List.of(), List.of(),
							"Nothing is recorded yet. Tell the assistant about your decision or fill in the table.");
		}
		List<RequiredInput> required = new ArrayList<>();
		List<RequiredInput> missing = new ArrayList<>();
		for (Need n : needs) {
			String state = stateOf.apply(n.key());
			boolean ok = "KNOWN".equals(state) || "NOT_APPLICABLE".equals(state);
			String label = DecisionFields.find(DecisionFields.Scope.SHEET, n.key()).map(DecisionFields.Def::label).orElse(n.key());
			RequiredInput r = new RequiredInput(n.key(), label, state == null ? "NOT_SUPPLIED" : state, ok, n.why());
			required.add(r);
			if (!ok) {
				missing.add(r);
			}
		}
		if (missing.isEmpty()) {
			return new AnalysisReadiness(contract, "READY", true, required, List.of(), "Everything the savings evaluation needs is recorded.");
		}
		StringBuilder msg = new StringBuilder("The savings evaluation cannot run yet. Still needed: ");
		for (int i = 0; i < missing.size(); i++) {
			msg.append(i == 0 ? "" : "; ").append(missing.get(i).label()).append(" (").append(missing.get(i).why()).append(")");
		}
		msg.append(". Nothing is assumed in their place.");
		return new AnalysisReadiness(contract, "NEEDS_INFORMATION", false, required, List.copyOf(missing), msg.toString());
	}
}
