package com.novaris.lifesimulator.service.simulation;

import static com.novaris.lifesimulator.service.simulation.Models.TODAY;
import static com.novaris.lifesimulator.service.simulation.Models.d;
import static com.novaris.lifesimulator.service.simulation.Models.individual;
import static com.novaris.lifesimulator.service.simulation.Models.objective;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryPeriod;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.TrajectoryResult;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;

/** Month-by-month projection with hand-derived balances. */
class TrajectoryProjectorTests {

	/** inflow 3000, outflow 2800 => +200 a month. */
	private static SimulationModel base(SimulationModel.Objective... objectives) {
		return individual("40", null, "3000", "2800", "0", objectives);
	}

	@Test
	void cash_accumulates_the_monthly_balance_from_the_opening_balance() {
		TrajectoryResult r = TrajectoryProjector.project(base(), List.of(), 3, d("1000"), TODAY);
		assertEquals(4, r.periods().size());
		assertEquals(List.of(d("1000.00"), d("1200.00"), d("1400.00"), d("1600.00")), r.periods().stream().map(TrajectoryPeriod::cashBalance).toList());
		assertFalse(r.openingBalanceAssumed());
	}

	@Test
	void month_zero_is_the_saved_plan_exactly() {
		SimulationModel m = base(objective("A", "HIGH", "PLANNING", "2027-06-30", "50", "100"));
		TrajectoryPeriod zero = TrajectoryProjector.project(m, List.of(), 6, d("0"), TODAY).periods().get(0);
		assertEquals(0, zero.month());
		assertEquals(TODAY, zero.date());
		assertEquals(m.monthlyBalance(), zero.monthlyBalance());
		assertEquals(SimulationEngine.conflicts(m, TODAY).size(), zero.conflictCount());
		assertEquals(d("-10.00"), zero.timeBalance());
	}

	@Test
	void a_missing_opening_balance_is_assumed_zero_and_disclosed() {
		TrajectoryResult r = TrajectoryProjector.project(base(), List.of(), 2, null, TODAY);
		assertTrue(r.openingBalanceAssumed());
		assertEquals(d("0.00"), r.openingBalance());
		assertTrue(r.assumptions().stream().anyMatch(a -> a.contains("opening balance is assumed to be 0")));
	}

	@Test
	void an_objective_cost_is_charged_in_the_month_its_target_date_is_reached() {
		// 2027-02-14 is exactly 3 months after 2026-11-14; 2027-01-14 is 2 months.
		SimulationModel m = base(
				objective("EARLY", "MEDIUM", "PLANNING", "2027-01-14", "1", "2000"),
				objective("LATE", "MEDIUM", "PLANNING", "2027-02-14", "1", "1500"));
		TrajectoryResult r = TrajectoryProjector.project(m, List.of(), 3, d("1000"), TODAY);

		assertEquals(d("0.00"), r.periods().get(1).dueObjectiveCosts());
		assertEquals(d("2000.00"), r.periods().get(2).dueObjectiveCosts());
		assertEquals(d("-600.00"), r.periods().get(2).fundedBalance()); // 1400 - 2000
		assertEquals(d("3500.00"), r.periods().get(3).dueObjectiveCosts());
		assertEquals(d("-1900.00"), r.periods().get(3).fundedBalance()); // 1600 - 3500
		assertEquals(2, r.firstFundingShortfallMonth());
		assertEquals(d("-1900.00"), r.endingFundedBalance());
	}

	@Test
	void a_funded_objective_is_reported_as_funded_at_its_due_month() {
		SimulationModel m = base(objective("A", "MEDIUM", "PLANNING", "2027-02-14", "1", "1500"));
		TrajectoryResult r = TrajectoryProjector.project(m, List.of(), 6, d("1000"), TODAY);
		var outlook = r.objectiveOutlook().get(0);
		assertEquals(3, outlook.dueMonth());
		assertTrue(outlook.fundedAtDue()); // 1600 - 1500 = 100
		assertTrue(outlook.timeFeasibleAtDue());
		assertNull(r.firstFundingShortfallMonth());
	}

	@Test
	void objectives_without_a_target_date_are_never_charged() {
		TrajectoryResult r = TrajectoryProjector.project(base(objective("A", "LOW", "PLANNING", null, "1", "99999")), List.of(), 12, d("0"), TODAY);
		assertEquals(d("0.00"), r.periods().get(12).dueObjectiveCosts());
		assertTrue(r.objectiveOutlook().isEmpty());
	}

	@Test
	void a_change_applies_from_its_effective_month_on() {
		Change raise = Change.of(ChangeType.ADD_MONTHLY_OUTFLOW, d("300")).atMonth(2);
		TrajectoryResult r = TrajectoryProjector.project(base(), List.of(raise), 3, d("1000"), TODAY);
		assertEquals(d("200.00"), r.periods().get(1).monthlyBalance());
		assertEquals(d("-100.00"), r.periods().get(2).monthlyBalance());
		assertEquals(d("-100.00"), r.periods().get(3).monthlyBalance());
		assertEquals(List.of(d("1000.00"), d("1200.00"), d("1100.00"), d("1000.00")), r.periods().stream().map(TrajectoryPeriod::cashBalance).toList());
	}

	@Test
	void conflicts_appear_in_the_month_their_date_passes() {
		SimulationModel m = base(objective("A", "LOW", "PLANNING", "2027-01-14", "1", "0"));
		TrajectoryResult r = TrajectoryProjector.project(m, List.of(), 4, d("0"), TODAY);
		// The target date is reached at month 2; PAST_DEADLINE needs the date to be strictly passed, so month 3.
		assertEquals(3, r.firstConflictMonthByType().get("PAST_DEADLINE"));
	}

	@Test
	void the_first_time_deficit_month_is_found_when_effort_grows() {
		// available 40 - 30 = 10; objective A needs 5 => +5, until month 4 when it needs 12 => -2.
		SimulationModel m = individual("40", "30", "0", "0", "0", objective("A", "LOW", "PLANNING", null, "5", "0"));
		Change grow = Change.targeted(ChangeType.SET_OBJECTIVE_HOURS, "A", d("12")).atMonth(4);
		TrajectoryResult r = TrajectoryProjector.project(m, List.of(grow), 6, d("0"), TODAY);
		assertEquals(d("5.00"), r.periods().get(3).timeBalance());
		assertEquals(d("-2.00"), r.periods().get(4).timeBalance());
		assertEquals(4, r.firstTimeDeficitMonth());
		assertTrue(r.firstConflictMonthByType().containsKey("TIME_DEFICIT"));
		assertEquals(4, r.firstConflictMonthByType().get("TIME_DEFICIT"));
	}

	@Test
	void the_horizon_is_bounded() {
		assertThrows(IllegalArgumentException.class, () -> TrajectoryProjector.project(base(), List.of(), 0, null, TODAY));
		assertThrows(IllegalArgumentException.class, () -> TrajectoryProjector.project(base(), List.of(), 61, null, TODAY));
		assertEquals(61, TrajectoryProjector.project(base(), List.of(), 60, null, TODAY).periods().size());
	}

	@Test
	void the_same_input_gives_the_same_projection() {
		SimulationModel m = base(objective("A", "HIGH", "PLANNING", "2027-06-30", "5", "800"));
		assertEquals(TrajectoryProjector.project(m, List.of(), 24, d("500"), TODAY), TrajectoryProjector.project(m, List.of(), 24, d("500"), TODAY));
	}

	@Test
	void months_until_rounds_up_to_whole_months() {
		assertEquals(0, TrajectoryProjector.monthsUntil(TODAY, TODAY));
		assertEquals(0, TrajectoryProjector.monthsUntil(TODAY, LocalDate.of(2026, 10, 1)));
		assertEquals(1, TrajectoryProjector.monthsUntil(TODAY, LocalDate.of(2026, 11, 15)));
		assertEquals(1, TrajectoryProjector.monthsUntil(TODAY, LocalDate.of(2026, 12, 14)));
		assertEquals(2, TrajectoryProjector.monthsUntil(TODAY, LocalDate.of(2026, 12, 15)));
	}
}
