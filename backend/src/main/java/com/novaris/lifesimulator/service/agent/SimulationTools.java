package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DecisionComparison;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.PrioritizationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SimulationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryResult;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.simulation.Change;
import com.novaris.lifesimulator.service.simulation.DecisionScorer;
import com.novaris.lifesimulator.service.simulation.GoalPrioritizer;
import com.novaris.lifesimulator.service.simulation.InputKnowledge;
import com.novaris.lifesimulator.service.simulation.KnownModel;
import com.novaris.lifesimulator.service.simulation.RiskAnalyzer;
import com.novaris.lifesimulator.service.simulation.RiskAnalyzer.UncertainInput;
import com.novaris.lifesimulator.service.simulation.SimulationEngine;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel;
import com.novaris.lifesimulator.service.simulation.SimulationModel.RiskFactor;
import com.novaris.lifesimulator.service.simulation.TrajectoryProjector;

import tools.jackson.databind.JsonNode;

/**
 * The tools that run the deterministic engine. Each one validates its arguments strictly, then calls pure engine code
 * over the immutable model; none reads or writes the database.
 */
public final class SimulationTools {

	private SimulationTools() {
	}

	/** The saved plan as the engine sees it: figures, findings and a compact list of what is in it. */
	@Component
	public static class GetEntitySummaryTool implements AgentTool {

		@Override public String name() { return "get_entity_summary"; }
		@Override public CapabilityId capability() { return CapabilityId.AI_REASONING_COPILOT; }
		@Override public String description() { return "Reads the current figures, findings and contents of the plan being analysed."; }
		@Override public String arguments() { return "none"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			new ArgReader(name(), args).throwIfInvalid();
			return new ValidatedStep(name(), Map.of());
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			SimulationResult baseline = SimulationEngine.simulate(ctx.known(), List.of(), ctx.today());
			List<Map<String, Object>> objectives = new ArrayList<>();
			ctx.model().objectives().forEach(o -> {
				Map<String, Object> row = new LinkedHashMap<>();
				boolean hoursKnown = !ctx.knowledge().objectiveHoursUnknown().contains(o.id());
				boolean costKnown = !ctx.knowledge().objectiveCostUnknown().contains(o.id());
				row.put("name", o.name());
				row.put("priority", o.priority());
				row.put("status", o.status());
				row.put("targetDate", o.targetDate() == null ? null : o.targetDate().toString());
				row.put("weeklyHours", hoursKnown ? o.weeklyHours() : null);
				row.put("cost", costKnown ? o.cost() : null);
				row.put("progressPercent", o.progressPercent());
				objectives.add(row);
			});
			Map<String, Object> data = new LinkedHashMap<>();
			data.put("result", baseline);
			data.put("objectives", objectives);
			data.put("commitmentCount", ctx.model().commitments().size());
			data.put("riskFactorCount", ctx.model().risks().size());
			return StepOutcome.completed(name(), capability(), AgentJson.tree(data));
		}
	}

	@Component
	public static class RunSimulationTool implements AgentTool {

		@Override public String name() { return "run_simulation"; }
		@Override public CapabilityId capability() { return CapabilityId.PERSONAL_DECISION_SIMULATION; }
		@Override public String description() { return "Runs the deterministic engine on the saved plan and on what-if scenarios made of typed changes."; }
		@Override public String arguments() { return "scenarios: up to 6 of {name, changes:[{type, target?, name?, value?, value2?, priority?, date?}]}; may be empty to evaluate only the current plan"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			JsonNode list = reader.array("scenarios", SimulationEngine.MAX_SCENARIOS);
			List<Scenario> scenarios = ChangeParser.parseScenarios("scenario", list, context.domain(), reader, SimulationEngine.MAX_SCENARIOS, false);
			reader.throwIfInvalid();
			return new ValidatedStep(name(), scenarios);
		}

		@Override
		@SuppressWarnings("unchecked")
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			SimulationResult result = SimulationEngine.simulate(ctx.known(), (List<Scenario>) step.args(), ctx.today());
			return StepOutcome.completed(name(), capability(), AgentJson.tree(result));
		}
	}

	@Component
	public static class CompareAlternativesTool implements AgentTool {

		private record Args(List<Scenario> alternatives, Map<String, BigDecimal> weights) {
		}

		@Override public String name() { return "compare_alternatives"; }
		@Override public CapabilityId capability() { return CapabilityId.ADVANCED_DECISION_INTELLIGENCE; }
		@Override public String description() { return "Compares alternatives with the current plan on weighted criteria chosen from a fixed catalog of engine metrics, with per-criterion contributions, trade-offs and ranking stability."; }
		@Override public String arguments() { return "alternatives: 1 to 6 of {name, changes:[...]}; weights: optional map from criteria to non-negative numbers, criteria in {" + String.join(", ", DecisionScorer.CATALOG)
				+ "}; only criteria with a weight above zero count (default: TIME_BALANCE, MONTHLY_BALANCE, CONFLICT_COUNT equally)"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			JsonNode list = reader.array("alternatives", SimulationEngine.MAX_SCENARIOS);
			List<Scenario> alternatives = ChangeParser.parseScenarios("alternative", list, context.domain(), reader, SimulationEngine.MAX_SCENARIOS, true);
			Map<String, BigDecimal> weights = new LinkedHashMap<>();
			JsonNode w = reader.object("weights");
			if (w != null) {
				ArgReader wr = new ArgReader(name() + " weights", w);
				for (String criterion : DecisionScorer.CATALOG) {
					BigDecimal v = wr.decimal(criterion, false, BigDecimal.ZERO, BigDecimal.valueOf(1000));
					if (v != null) {
						weights.put(criterion, v);
					}
				}
				wr.finish();
				reader.addErrors(wr.errors());
				if (!weights.isEmpty() && weights.values().stream().allMatch(v -> v.signum() == 0)) {
					reader.error("weights must not all be zero.");
				}
			}
			reader.throwIfInvalid();
			return new ValidatedStep(name(), new Args(alternatives, weights));
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			Args a = (Args) step.args();
			DecisionComparison result = DecisionScorer.compare(ctx.known(), a.alternatives(), a.weights(), ctx.today());
			return StepOutcome.completed(name(), capability(), AgentJson.tree(result));
		}
	}

	@Component
	public static class ProjectTrajectoryTool implements AgentTool {

		private record Args(int months, BigDecimal openingBalance, List<Change> changes) {
		}

		@Override public String name() { return "project_trajectory"; }
		@Override public CapabilityId capability() { return CapabilityId.LONG_TERM_TRAJECTORY_SIMULATION; }
		@Override public String description() { return "Projects the plan month by month (cash, due objective costs, time balance, first conflicts)."; }
		@Override public String arguments() { return "months: 1..60 (default 12); openingBalance: optional number; changes: optional list like in run_simulation, each may carry effectiveMonth"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			Integer months = reader.integer("months", false, 1, TrajectoryProjector.MAX_MONTHS);
			BigDecimal opening = reader.decimal("openingBalance", false, ChangeParser.MAX_MONEY.negate(), ChangeParser.MAX_MONEY);
			JsonNode changes = reader.array("changes", SimulationEngine.MAX_CHANGES_PER_SCENARIO);
			List<Change> parsed = ChangeParser.parseList("changes", changes, context.domain(), reader);
			reader.throwIfInvalid();
			return new ValidatedStep(name(), new Args(months == null ? 12 : months, opening, parsed));
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			Args a = (Args) step.args();
			TrajectoryResult result = TrajectoryProjector.project(ctx.known(), a.changes(), a.months(), a.openingBalance(), ctx.today());
			if (!TrajectoryProjector.hasAnyFigure(result)) {
				return StepOutcome.skipped(name(), capability(), "Not calculated: a projection needs the monthly income and expenses (for the money) or the weekly capacity and the hours of a goal (for the time), and none of these is known yet.");
			}
			return StepOutcome.completed(name(), capability(), AgentJson.tree(result));
		}
	}

	/** A savings goal evaluated by {@link com.novaris.lifesimulator.service.simulation.SavingsGoalEvaluator}; income and expenses come from the model. */
	@Component
	public static class EvaluateSavingsGoalTool implements AgentTool {

		private record Args(BigDecimal target, int months, BigDecimal startingSavings) {
		}

		@Override public String name() { return "evaluate_savings_goal"; }
		@Override public CapabilityId capability() { return CapabilityId.PERSONAL_DECISION_SIMULATION; }
		@Override public String description() { return "Evaluates a savings goal exactly: required saving per month, projected savings at the deadline, gap and months needed, from the recorded income and expenses."; }
		@Override public String arguments() { return "target: amount to save (> 0); months: 1..60; startingSavings: savings held now (>= 0)"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			BigDecimal target = reader.decimal("target", true, new BigDecimal("0.01"), ChangeParser.MAX_MONEY);
			Integer months = reader.integer("months", true, 1, TrajectoryProjector.MAX_MONTHS);
			BigDecimal start = reader.decimal("startingSavings", true, BigDecimal.ZERO, ChangeParser.MAX_MONEY);
			reader.throwIfInvalid();
			return new ValidatedStep(name(), new Args(target, months, start));
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			Args a = (Args) step.args();
			InputKnowledge k = ctx.knowledge();
			if (!k.inflow() || !k.outflow()) {
				return StepOutcome.skipped(name(), capability(), "Not calculated: a savings goal needs both the monthly income and the monthly expenses, and "
						+ (!k.inflow() && !k.outflow() ? "neither is" : !k.inflow() ? "the income is not" : "the expenses are not") + " recorded.");
			}
			var result = com.novaris.lifesimulator.service.simulation.SavingsGoalEvaluator.evaluate(a.target(), a.months(), a.startingSavings(),
					ctx.model().monthlyInflow(), ctx.model().monthlyOutflow());
			return StepOutcome.completed(name(), capability(), AgentJson.tree(result));
		}
	}

	@Component
	public static class AnalyzeRiskTool implements AgentTool {

		private record Args(List<BigDecimal> percents, List<UncertainInput> ranges, int samples, Long seed, List<RiskFactor> extraRisks) {
		}

		@Override public String name() { return "analyze_risk"; }
		@Override public CapabilityId capability() { return CapabilityId.RISK_UNCERTAINTY_ANALYSIS; }
		@Override public String description() { return "Exact sensitivity of the plan, margins before it breaks, a risk register weighted only by supplied probabilities, and optional seeded sampling over supplied ranges."; }
		@Override public String arguments() { return "sensitivityPercents: up to 4 numbers 1..90 (default 10, 20); ranges: up to 4 of {driver: MONTHLY_INFLOW|MONTHLY_OUTFLOW|CAPACITY|REQUIRED_HOURS, min, mode, max}; samples: up to 5000; seed: optional integer; extraRisks: up to 10 of {name, probability? 0..1, monthlyImpact?, weeklyHoursImpact?}"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			List<BigDecimal> percents = new ArrayList<>();
			JsonNode p = reader.array("sensitivityPercents", 4);
			if (p != null) {
				int i = 0;
				for (JsonNode n : p) {
					i++;
					BigDecimal v = ArgReader.toDecimal(n);
					if (v == null || v.compareTo(BigDecimal.ONE) < 0 || v.compareTo(BigDecimal.valueOf(90)) > 0) {
						reader.error("sensitivityPercents entry " + i + " must be a number between 1 and 90.");
					}
					else {
						percents.add(v);
					}
				}
			}
			List<UncertainInput> ranges = new ArrayList<>();
			JsonNode r = reader.array("ranges", 4);
			if (r != null) {
				int i = 0;
				for (JsonNode n : r) {
					i++;
					ArgReader rr = new ArgReader(name() + " range " + i, n);
					String driver = rr.oneOf("driver", java.util.Set.of("MONTHLY_INFLOW", "MONTHLY_OUTFLOW", "CAPACITY", "REQUIRED_HOURS"), null);
					if (driver == null && !rr.has("driver")) {
						rr.error("\"driver\" is required.");
					}
					BigDecimal max = ChangeParser.MAX_MONEY;
					BigDecimal min = rr.decimal("min", true, BigDecimal.ZERO, max);
					BigDecimal mode = rr.decimal("mode", true, BigDecimal.ZERO, max);
					BigDecimal hi = rr.decimal("max", true, BigDecimal.ZERO, max);
					rr.finish();
					if (rr.errors().isEmpty() && min != null && mode != null && hi != null && driver != null) {
						if (min.compareTo(mode) > 0 || mode.compareTo(hi) > 0) {
							rr.error("needs min <= mode <= max.");
						}
						else {
							ranges.add(new UncertainInput(driver, min, mode, hi));
						}
					}
					reader.addErrors(rr.errors());
				}
			}
			Integer samples = reader.integer("samples", false, 1, RiskAnalyzer.MAX_SAMPLES);
			Long seed = reader.longValue("seed");
			List<RiskFactor> risks = new ArrayList<>();
			JsonNode er = reader.array("extraRisks", 10);
			if (er != null) {
				int i = 0;
				for (JsonNode n : er) {
					i++;
					ArgReader rr = new ArgReader(name() + " risk " + i, n);
					String name = rr.string("name", true, 120);
					BigDecimal probability = rr.decimal("probability", false, BigDecimal.ZERO, BigDecimal.ONE);
					BigDecimal money = rr.decimal("monthlyImpact", false, BigDecimal.ZERO, ChangeParser.MAX_MONEY);
					BigDecimal hours = rr.decimal("weeklyHoursImpact", false, BigDecimal.ZERO, context.domain().maxCapacity());
					rr.finish();
					if (money == null && hours == null) {
						rr.error("needs a monthlyImpact, a weeklyHoursImpact or both.");
					}
					if (rr.errors().isEmpty() && name != null) {
						risks.add(new RiskFactor("assumed:" + i, name, probability, money == null ? BigDecimal.ZERO : money,
								hours == null ? BigDecimal.ZERO : hours));
					}
					reader.addErrors(rr.errors());
				}
			}
			reader.throwIfInvalid();
			return new ValidatedStep(name(), new Args(percents, ranges, samples == null ? RiskAnalyzer.DEFAULT_SAMPLES : samples, seed, risks));
		}

		@Override
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			Args a = (Args) step.args();
			SimulationModel model = ctx.model();
			if (!a.extraRisks().isEmpty()) {
				List<RiskFactor> all = new ArrayList<>(model.risks());
				all.addAll(a.extraRisks());
				model = new SimulationModel(model.domain(), model.name(), model.capacity(), model.commitments(), model.objectives(),
						model.monthlyInflow(), model.monthlyOutflow(), model.reserveTarget(), all);
			}
			RiskResult result = RiskAnalyzer.analyze(new KnownModel(model, ctx.knowledge()), a.percents(), a.ranges(), a.samples(), a.seed(), ctx.today());
			if (result.sensitivity().isEmpty() && result.margins().isEmpty() && result.register() == null && result.sampling() == null) {
				return StepOutcome.skipped(name(), capability(), "Not calculated: " + String.join(" ", result.warnings()));
			}
			return StepOutcome.completed(name(), capability(), AgentJson.tree(result));
		}
	}

	@Component
	public static class PrioritizeGoalsTool implements AgentTool {

		@Override public String name() { return "prioritize_goals"; }
		@Override public CapabilityId capability() { return CapabilityId.GOAL_OPTIMIZATION_PRIORITIZATION; }
		@Override public String description() { return "Scores active goals or objectives and selects the best set that fits the weekly effort, the funding limit and the dependencies."; }
		@Override public String arguments() { return "fundingLimit: optional non-negative number (default: 12 months of the positive monthly balance, disclosed as an assumption)"; }

		@Override
		public ValidatedStep validate(JsonNode args, ValidationContext context) {
			ArgReader reader = new ArgReader(name(), args);
			BigDecimal limit = reader.decimal("fundingLimit", false, BigDecimal.ZERO, ChangeParser.MAX_MONEY);
			reader.throwIfInvalid();
			return new ValidatedStep(name(), limit == null ? Map.of() : Map.of("fundingLimit", limit));
		}

		@Override
		@SuppressWarnings("unchecked")
		public StepOutcome execute(ValidatedStep step, ExecutionContext ctx) {
			BigDecimal limit = ((Map<String, BigDecimal>) step.args()).get("fundingLimit");
			PrioritizationResult result = GoalPrioritizer.prioritize(ctx.known(), limit, ctx.today());
			return StepOutcome.completed(name(), capability(), AgentJson.tree(result));
		}
	}
}
