package com.novaris.lifesimulator.service.simulation;

import static com.novaris.lifesimulator.service.simulation.Models.TODAY;
import static com.novaris.lifesimulator.service.simulation.Models.d;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DecisionComparison;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.PrioritizationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SimulationResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryResult;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.RiskAnalyzer.UncertainInput;
import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

/**
 * The largest model the application accepts (500 items in one entity) through every analysis at its maximum setting.
 * The time limit is deliberately generous: it exists to catch an accidental quadratic or exponential step, not to
 * benchmark. Results must also be reproducible, because the stored analysis is never recalculated.
 */
class EngineScaleTests {

	private static final String[] PRIORITIES = {"HIGH", "MEDIUM", "LOW"};
	private static final String[] STATUSES = {"PLANNING", "IN_PROGRESS", "ON_HOLD", "COMPLETED"};

	private static SimulationModel largest() {
		List<Objective> objectives = new ArrayList<>();
		for (int i = 0; i < 500; i++) {
			String dependsOn = i > 0 && i % 7 == 0 ? "o" + (i - 1) : null;
			objectives.add(dependsOn == null
					? Models.objective("o" + i, PRIORITIES[i % 3], STATUSES[i % 4], "2027-" + String.format("%02d", 1 + i % 12) + "-15", String.valueOf(1 + i % 9), String.valueOf(100 * (1 + i % 20)))
					: Models.objective("o" + i, PRIORITIES[i % 3], STATUSES[i % 4], "2027-" + String.format("%02d", 1 + i % 12) + "-15", String.valueOf(1 + i % 9), String.valueOf(100 * (1 + i % 20)), "0", dependsOn));
		}
		return Models.individual("400", "120", "90000", "60000", "20000", objectives.toArray(Objective[]::new));
	}

	private static List<Scenario> scenarios() {
		List<Scenario> list = new ArrayList<>();
		for (int s = 0; s < SimulationEngine.MAX_SCENARIOS; s++) {
			List<Change> changes = new ArrayList<>();
			for (int c = 0; c < 20; c++) {
				changes.add(Change.of(c % 2 == 0 ? ChangeType.SET_CAPACITY : ChangeType.SET_MONTHLY_INFLOW, d(String.valueOf(300 + s * 10 + c))));
			}
			list.add(new Scenario("Scenario " + s, changes));
		}
		return list;
	}

	@Test
	void every_analysis_finishes_in_seconds_on_the_largest_model_and_is_reproducible() {
		SimulationModel model = largest();
		long started = System.nanoTime();

		SimulationResult simulation = SimulationEngine.simulate(model, scenarios(), TODAY);
		TrajectoryResult trajectory = TrajectoryProjector.project(model, List.of(), TrajectoryProjector.MAX_MONTHS, BigDecimal.ZERO, TODAY);
		List<UncertainInput> ranges = List.of(new UncertainInput("MONTHLY_INFLOW", d("70000"), d("90000"), d("100000")),
				new UncertainInput("MONTHLY_OUTFLOW", d("55000"), d("60000"), d("70000")), new UncertainInput("CAPACITY", d("350"), d("400"), d("420")));
		RiskResult risk = RiskAnalyzer.analyze(model, null, ranges, 5000, 7L, TODAY);
		RiskResult again = RiskAnalyzer.analyze(model, null, ranges, 5000, 7L, TODAY);
		PrioritizationResult priorities = GoalPrioritizer.prioritize(model, d("250000"), TODAY);
		DecisionComparison comparison = DecisionScorer.compare(model, scenarios(), null, TODAY);

		long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
		assertTrue(seconds < 30, "all analyses of the largest model took " + seconds + " s");

		assertEquals(SimulationEngine.MAX_SCENARIOS, simulation.scenarios().size());
		assertEquals(TrajectoryProjector.MAX_MONTHS + 1, trajectory.periods().size(), "month 0 plus one period per month");
		assertEquals(risk.sampling().monthlyBalance(), again.sampling().monthlyBalance(), "the same seed gives the same percentiles");
		assertEquals(risk.sampling().timeBalance(), again.sampling().timeBalance());
		assertEquals(risk.sampling().probabilityTimeDeficit(), again.sampling().probabilityTimeDeficit());
		assertTrue(priorities.objectives().size() > 14, "more active objectives than the exact search handles, so the greedy method is used");
		assertTrue(priorities.method().toLowerCase().contains("greedy"), "the method is labelled: " + priorities.method());
		assertEquals(SimulationEngine.MAX_SCENARIOS + 1, comparison.ranking().size(), "the current plan plus every alternative");
	}

	@Test
	void the_same_model_always_gives_the_same_simulation() {
		SimulationModel model = largest();
		assertEquals(SimulationEngine.simulate(model, scenarios(), TODAY), SimulationEngine.simulate(model, scenarios(), TODAY));
	}
}
