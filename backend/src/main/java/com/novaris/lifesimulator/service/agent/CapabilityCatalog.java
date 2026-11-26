package com.novaris.lifesimulator.service.agent;

import java.util.List;

import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityDescriptor;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.agent.CapabilityContract.ImplementationStatus;
import com.novaris.lifesimulator.service.simulation.DecisionScorer;

/**
 * The declared definition of the nine approved capabilities. This is the single place where a capability's scope and
 * status are stated. {@link CapabilityContractService} lowers a declared status when a listed tool is not registered,
 * and {@code CapabilityContractTests} fails if a capability is declared IMPLEMENTED without a test-covered tool.
 */
final class CapabilityCatalog {

	/** 1.1.0: Advanced Decision Intelligence became fully available (criteria chosen from a catalog of eight metrics). */
	static final String CONTRACT_VERSION = "1.1.0";

	private static final List<String> ALL = List.of("INDIVIDUAL", "COMPANY", "PLATFORM");
	private static final String STANDARD_CHANGES = "changes: list of {type, target?, name?, value?, value2?, priority?, date?, effectiveMonth?}, type one of the listed change types";

	private CapabilityCatalog() {
	}

	static List<CapabilityDescriptor> all() {
		return List.of(
				new CapabilityDescriptor(CapabilityId.AI_REASONING_COPILOT, "AI Reasoning Copilot",
						"Conversational assistant that understands objectives, gathers information naturally, saves it through validated operations, coordinates the tools and explains verified results.",
						"Let the user describe their situation in plain language instead of filling forms, and understand the results without reading tables.",
						ALL, List.of("A message from the user"), List.of("Saved goals, schedule, budget or entity items for context"),
						List.of("get_entity_summary"),
						"A chat message; for analysis an objective in plain language.",
						"A reply, proposed data operations (saved or awaiting confirmation), clarifying questions, and for analysis a structured result with an explanation.",
						List.of("Every proposed operation is validated by the backend before it is saved.",
								"Numbers the user did not state are not saved without confirmation.",
								"Every number in an explanation must come from a verified result."),
						List.of("Needs a configured and reachable AI provider for conversation and explanations; calculations never depend on it.",
								"Changing or deleting existing data always needs explicit confirmation."),
						ImplementationStatus.IMPLEMENTED, List.of(),
						List.of("Cannot call anything that is not a registered tool.", "Understands only what the user writes; it does not read external sources.")),

				new CapabilityDescriptor(CapabilityId.ADVANCED_DECISION_INTELLIGENCE, "Advanced Decision Intelligence",
						"Compares several alternatives against the current plan on weighted criteria chosen from a documented catalog of exact engine metrics, with per-criterion contributions, trade-offs and a check of how stable the ranking is.",
						"Make the trade-offs between alternatives visible and traceable to exact figures.",
						ALL, List.of("At least one alternative described as a list of changes"), List.of("Criterion weights"),
						List.of("compare_alternatives"),
						"alternatives: up to 6 of {name, " + STANDARD_CHANGES + "}; weights: optional map from criteria to non-negative numbers, criteria in {"
								+ String.join(", ", DecisionScorer.CATALOG) + "}; only criteria with a weight above zero count.",
						"Ranking with scores, raw values and contributions, best alternative per criterion, trade-offs, ranking stability, new and resolved conflicts.",
						List.of("Alternative names are unique and at most 120 characters.", "Weights are non-negative and not all zero.", "At most 6 alternatives and 20 changes each.",
								"Criteria must be in the catalog; unknown criteria are rejected."),
						List.of("Read-only: nothing is changed in the user's data."),
						ImplementationStatus.IMPLEMENTED, List.of(CapabilityId.PERSONAL_DECISION_SIMULATION),
						List.of("Criteria come from a fixed catalog of eight engine metrics with a fixed direction each; formulas written by the user are not supported.",
								"Without weights the three default criteria (time balance, monthly balance, conflicts) count equally.",
								"The score is a decision aid, not a verdict.")),

				new CapabilityDescriptor(CapabilityId.PERSONAL_DECISION_SIMULATION, "Personal Decision Simulation",
						"Runs the universal deterministic engine on the saved plan and on what-if scenarios built from typed changes, reporting exact metrics, deltas and conflicts.",
						"Show what would happen to time, money and conflicts before committing to a change in real life.",
						ALL, List.of("Saved goals, schedule and budget (for an individual) or entity items (company, platform)"), List.of("Scenarios"),
						List.of("run_simulation", "evaluate_savings_goal"),
						"scenarios: up to 6 of {name, " + STANDARD_CHANGES + "}; may be empty to evaluate the current plan. A savings goal: target, months, startingSavings.",
						"Baseline metrics and conflicts; per scenario the metrics, deltas, resolved and added conflicts, and warnings for changes that could not be applied.",
						List.of("Change types come from a closed list.", "Values are bounded; targets must name an existing item."),
						List.of("Read-only.", "Deterministic: the same inputs always give the same result."),
						ImplementationStatus.IMPLEMENTED, List.of(), List.of("Weekly effort and monthly money only; recurring events are averaged per week.")),

				new CapabilityDescriptor(CapabilityId.INDEPENDENT_PRODUCT_ARCHITECTURE, "Independent Product Architecture",
						"An architectural requirement, not a user feature: Life Simulator is a self-contained modular monolith with no dependency on any other product or project, and its layering is enforced by tests.",
						"Keep the product independently runnable and maintainable.",
						ALL, List.of(), List.of(), List.of(), "None.", "None.",
						List.of("Layering is checked by ArchitectureRulesTests.", "No dependency on external project tooling is allowed in source, schema or manifests."),
						List.of("Enforced at build time."),
						ImplementationStatus.IMPLEMENTED, List.of(), List.of("It has no tool and no screen of its own.")),

				new CapabilityDescriptor(CapabilityId.LONG_TERM_TRAJECTORY_SIMULATION, "Long-Term Life Trajectory Simulation",
						"Projects the plan month by month for up to 60 months: cash balance, objective costs as their target dates are reached, weekly time balance and when conflicts first appear.",
						"See how today's plan and its alternatives play out over time.",
						ALL, List.of("Saved plan"), List.of("Opening balance", "Changes with an effective month"),
						List.of("project_trajectory"),
						"months: 1..60; openingBalance: optional number; " + STANDARD_CHANGES + " (effectiveMonth = month the change starts).",
						"One period per month with balances, due costs, funded balance, time balance and conflict count; first shortfall and deficit months; per-objective outlook; assumptions.",
						List.of("Horizon between 1 and 60 months.", "An unknown opening balance is assumed to be 0 and disclosed."),
						List.of("Read-only.", "No inflation, growth or interest is assumed: income and costs stay as saved unless a change says otherwise."),
						ImplementationStatus.IMPLEMENTED, List.of(CapabilityId.PERSONAL_DECISION_SIMULATION),
						List.of("Speculative projections are not made: every curve follows from the saved figures and explicit changes.")),

				new CapabilityDescriptor(CapabilityId.RISK_UNCERTAINTY_ANALYSIS, "Risk & Uncertainty Analysis",
						"Exact sensitivity of the plan to changes in income, costs, capacity, effort and objective costs; margins before the plan breaks; a risk register weighted only by probabilities the user supplied; optional seeded sampling over ranges the user supplied.",
						"Show how fragile the plan is and which inputs matter most, without inventing probabilities.",
						ALL, List.of("Saved plan"), List.of("Risk factors with probability and impact", "Ranges (minimum, most likely, maximum) for uncertain inputs"),
						List.of("analyze_risk"),
						"sensitivityPercents: up to 4 numbers between 1 and 90; ranges: up to 4 of {driver, min, mode, max}; samples: up to 5000; seed: optional integer; extraRisks: up to 10 of {name, probability?, monthlyImpact?, weeklyHoursImpact?}.",
						"Sensitivity rows, driver rankings, margins, risk register, optional percentiles and probabilities.",
						List.of("Probabilities are between 0 and 1.", "Ranges satisfy 0 <= min <= most likely <= max."),
						List.of("Read-only.", "Sampling is seeded and reproducible; its output is an estimate of the supplied ranges, never a forecast."),
						ImplementationStatus.IMPLEMENTED, List.of(CapabilityId.PERSONAL_DECISION_SIMULATION),
						List.of("A risk without a probability is listed but never weighted.")),

				new CapabilityDescriptor(CapabilityId.GOAL_OPTIMIZATION_PRIORITIZATION, "Goal Optimization & Prioritization",
						"Scores active goals or objectives with an explicit formula and selects the best set that fits the available weekly effort, the funding limit and the dependencies.",
						"Decide what to pursue now and what to defer, with a reason for each.",
						ALL, List.of("Saved goals or objectives"), List.of("Funding limit"),
						List.of("prioritize_goals"),
						"fundingLimit: optional non-negative number.",
						"Ranked list with score, decision (PURSUE_NOW, DEFER, BLOCKED, COMPLETED) and reason; totals; method and assumptions.",
						List.of("Funding limit is non-negative."),
						List.of("Read-only: it recommends and never edits goals.", "Exact search up to 14 active objectives, greedy above and labelled so."),
						ImplementationStatus.IMPLEMENTED, List.of(), List.of("The score formula is fixed and shown; user-defined scoring is not supported.")),

				new CapabilityDescriptor(CapabilityId.DECISION_HISTORY_LEARNING, "Decision History & Learning",
						"Keeps versioned analyses and decision records, lets the user record the decision taken and later outcomes, and compares what was planned with what happened.",
						"Learn from past decisions and keep an auditable trail.",
						ALL, List.of("An analysis run"), List.of("Decision title", "Outcomes"),
						List.of("get_decision_history"),
						"limit: 1..10.",
						"Recent decisions and analyses of the signed-in user with their status; accuracy figures when outcomes exist.",
						List.of("History is private to the account that created it."),
						List.of("Read through this tool; recording decisions and outcomes is done by the user through the decision screens."),
						ImplementationStatus.IMPLEMENTED, List.of(CapabilityId.PERSONAL_DECISION_SIMULATION),
						List.of("Accuracy statistics need at least one recorded outcome.", "No learning across accounts.")),

				new CapabilityDescriptor(CapabilityId.DECISION_REPORTS_INSIGHTS, "Decision Reports & Insights",
						"Builds readable reports and rule-based insights from the verified results of an analysis, exportable as JSON, CSV and a print-ready HTML page.",
						"Share and review a decision with its figures, risks, assumptions and recommendations.",
						ALL, List.of("An analysis run"), List.of("Decision record", "History"),
						List.of("build_report"),
						"No arguments: it reads the results of the other steps of the same plan.",
						"Sections for summary, alternatives, trajectory, risks, priorities, assumptions and history, plus insights.",
						List.of("A report only contains numbers that are in the stored results."),
						List.of("Read-only: a report never recalculates anything."),
						ImplementationStatus.IMPLEMENTED, List.of(CapabilityId.PERSONAL_DECISION_SIMULATION),
						List.of("No server-side PDF; use the print-ready HTML page.")));
	}
}
