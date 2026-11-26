package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Metrics;
import com.novaris.lifesimulator.entity.GoalDependency;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.PlanningCalculator.Snapshot;
import com.novaris.lifesimulator.service.simulation.ModelAssembler;
import com.novaris.lifesimulator.service.simulation.SimulationEngine;
import com.novaris.lifesimulator.service.simulation.SimulationModel;

/**
 * The universal engine and the legacy {@link ConflictDetectionService} implement the same seven rules. For the same
 * stored data (an individual's goals, schedule and budget) they must agree on every number and every finding; this is
 * what keeps the two from drifting apart.
 */
class SimulationEngineParityTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 14);
	private final User owner = PlanningTestData.user(UUID.randomUUID(), "parity@example.test");
	private ExecutorService executor;
	private ConflictDetectionService legacy;

	@BeforeEach
	void setUp() {
		executor = Executors.newFixedThreadPool(2);
		legacy = new ConflictDetectionService(mock(ScheduleEventRepository.class), mock(LifeGoalRepository.class),
				mock(GoalDependencyRepository.class), mock(BudgetService.class), mock(CurrentUserService.class), executor);
	}

	@AfterEach
	void tearDown() {
		executor.shutdownNow();
	}

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static GoalDependency dependency(LifeGoal goal, LifeGoal dependsOn) {
		GoalDependency dep = new GoalDependency();
		dep.setGoal(goal);
		dep.setDependsOnGoal(dependsOn);
		return dep;
	}

	private void assertParity(Snapshot snapshot) {
		List<String> legacyFindings = legacy.detect(snapshot, snapshot.baselineInputs(), TODAY).stream()
				.map(c -> c.type() + ":" + c.severity()).sorted().toList();
		SimulationModel model = ModelAssembler.fromSnapshot(snapshot, "Your plan");
		List<ConflictResponse> engine = SimulationEngine.conflicts(model, TODAY);
		assertEquals(legacyFindings, engine.stream().map(c -> c.type() + ":" + c.severity()).sorted().toList());

		Metrics m = SimulationEngine.metrics(model, engine.size());
		assertEquals(snapshot.committedWeeklyHours(), m.committed());
		assertEquals(snapshot.availableWeeklyHours(), m.available());
		assertEquals(snapshot.requiredGoalHours(), m.required());
		assertEquals(snapshot.highPriorityRequiredHours(), m.highPriorityRequired());
		assertEquals(snapshot.baselineInputs().weeklyTimeBalance(), m.timeBalance());
		assertEquals(snapshot.baselineInputs().monthlyBalance(), m.monthlyBalance());
		assertEquals(snapshot.baselineInputs().savingsGap(), m.reserveGap());
		assertEquals(snapshot.activeGoalBudget(), m.activeObjectiveCost());
	}

	@Test
	void a_busy_plan_with_every_recurrence_and_a_cancelled_event() {
		List<ScheduleEvent> events = List.of(
				PlanningTestData.event(owner, 1, "09:00", 120, "WEEKLY"),
				PlanningTestData.event(owner, 2, "09:00", 240, "BIWEEKLY"),
				PlanningTestData.event(owner, 3, "09:00", 600, "MONTHLY"),
				PlanningTestData.event(owner, 4, "09:00", 100, "ONCE"),
				PlanningTestData.event(owner, 5, "09:00", 300, "WEEKLY", "FLEXIBLE", "CANCELLED"));
		List<LifeGoal> goals = List.of(
				PlanningTestData.goal(owner, "Thesis", "HIGH", "IN_PROGRESS", "10.50", "400.00", LocalDate.of(2027, 5, 1)),
				PlanningTestData.goal(owner, "Startup", "HIGH", "PLANNING", "8.25", "900.00", LocalDate.of(2027, 8, 1)),
				PlanningTestData.goal(owner, "Old", "LOW", "PLANNING", "2.00", "50.00", LocalDate.of(2026, 10, 1)),
				PlanningTestData.goal(owner, "Done", "HIGH", "COMPLETED", "30.00", "9999.00", LocalDate.of(2026, 1, 1)),
				PlanningTestData.goal(owner, "Parked", "MEDIUM", "ON_HOLD", "3.00", "700.00", LocalDate.of(2027, 1, 1)));
		assertParity(new Snapshot(events, goals, List.of(), d("30"), d("2000.00"), d("1900.00"), d("300.00")));
	}

	@Test
	void a_healthy_plan_has_no_findings_in_either_implementation() {
		List<LifeGoal> goals = List.of(PlanningTestData.goal(owner, "Read", "LOW", "PLANNING", "2.00", "10.00", LocalDate.of(2027, 5, 1)));
		Snapshot snapshot = new Snapshot(List.of(), goals, List.of(), d("40"), d("3000.00"), d("1000.00"), d("100.00"));
		assertParity(snapshot);
		assertFalse(legacy.detect(snapshot, snapshot.baselineInputs(), TODAY).stream().findAny().isPresent());
	}

	@Test
	void dependencies_in_progress_and_with_inverted_dates() {
		LifeGoal prerequisite = PlanningTestData.goal(owner, "Degree", "MEDIUM", "PLANNING", "5.00", "0.00", LocalDate.of(2027, 9, 1));
		LifeGoal early = PlanningTestData.goal(owner, "Job", "MEDIUM", "PLANNING", "5.00", "0.00", LocalDate.of(2027, 3, 1));
		LifeGoal running = PlanningTestData.goal(owner, "Practice", "LOW", "IN_PROGRESS", "1.00", "0.00", LocalDate.of(2028, 3, 1));
		List<GoalDependency> deps = List.of(dependency(early, prerequisite), dependency(running, prerequisite));
		assertParity(new Snapshot(List.of(), List.of(prerequisite, early, running), deps, d("40"), d("0.00"), d("0.00"), d("0.00")));
	}

	@Test
	void a_completed_prerequisite_or_goal_raises_no_dependency_finding() {
		LifeGoal prerequisite = PlanningTestData.goal(owner, "Degree", "MEDIUM", "COMPLETED", "5.00", "0.00", LocalDate.of(2027, 9, 1));
		LifeGoal job = PlanningTestData.goal(owner, "Job", "MEDIUM", "IN_PROGRESS", "5.00", "0.00", LocalDate.of(2027, 3, 1));
		assertParity(new Snapshot(List.of(), List.of(prerequisite, job), List.of(dependency(job, prerequisite)), d("40"), d("0.00"), d("0.00"), d("0.00")));
	}

	@Test
	void overlapping_and_touching_fixed_events() {
		List<ScheduleEvent> events = new ArrayList<>();
		events.add(PlanningTestData.event(owner, 1, "09:00", 120, "WEEKLY", "FIXED", "SCHEDULED"));
		events.add(PlanningTestData.event(owner, 1, "10:00", 60, "WEEKLY", "FIXED", "SCHEDULED"));
		events.add(PlanningTestData.event(owner, 1, "11:00", 60, "WEEKLY", "FIXED", "SCHEDULED"));
		events.add(PlanningTestData.event(owner, 2, "10:00", 60, "WEEKLY", "FIXED", "CANCELLED"));
		events.add(PlanningTestData.event(owner, 2, "10:30", 60, "WEEKLY", "FIXED", "SCHEDULED"));
		assertParity(new Snapshot(events, List.of(), List.of(), d("40"), d("0.00"), d("0.00"), d("0.00")));
	}

	@Test
	void money_rules_agree_at_the_boundaries() {
		LifeGoal goal = PlanningTestData.goal(owner, "Car", "LOW", "PLANNING", "1.00", "1200.00", LocalDate.of(2027, 5, 1));
		// balance exactly equals the savings target and the goal cost: neither rule fires
		assertParity(new Snapshot(List.of(), List.of(goal), List.of(), d("40"), d("3000.00"), d("1800.00"), d("1200.00")));
		// one cent less on both sides: both rules fire
		assertParity(new Snapshot(List.of(), List.of(goal), List.of(), d("40"), d("2999.99"), d("1800.00"), d("1200.00")));
	}
}
