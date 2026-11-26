package com.novaris.lifesimulator.service.simulation;

import static com.novaris.lifesimulator.service.simulation.Models.TODAY;
import static com.novaris.lifesimulator.service.simulation.Models.d;
import static com.novaris.lifesimulator.service.simulation.Models.individual;
import static com.novaris.lifesimulator.service.simulation.Models.objective;
import static com.novaris.lifesimulator.service.simulation.Models.withRisks;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.simulation.SimulationDtos.Margin;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.RiskResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SamplingResult;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.SensitivityRow;
import com.novaris.lifesimulator.service.simulation.RiskAnalyzer.UncertainInput;
import com.novaris.lifesimulator.service.simulation.SimulationModel.RiskFactor;

/** Risk analysis: exact sensitivity and margins, a register that never invents probabilities, reproducible sampling. */
class RiskAnalyzerTests {

	/** capacity 40, committed 5 => available 35; goals need 30 => time balance +5; money 3000 - 2000 = +1000; reserve 500. */
	private static SimulationModel base() {
		return individual("40", "5", "3000", "2000", "500",
				objective("A", "MEDIUM", "PLANNING", "2027-06-30", "20", "300"),
				objective("B", "MEDIUM", "PLANNING", "2027-06-30", "10", "200"));
	}

	private static SensitivityRow row(RiskResult r, String driver, String direction, String percent) {
		return r.sensitivity().stream()
				.filter(x -> x.driver().equals(driver) && x.direction().equals(direction) && x.percent().compareTo(d(percent)) == 0)
				.findFirst().orElseThrow();
	}

	private static Margin margin(RiskResult r, String name) {
		return r.margins().stream().filter(m -> m.name().equals(name)).findFirst().orElseThrow();
	}

	@Test
	void sensitivity_moves_one_input_and_reports_the_exact_effect() {
		RiskResult r = RiskAnalyzer.analyze(base(), List.of(d("10")), null, 0, null, TODAY);
		assertEquals(d("-300.00"), row(r, "INFLOW", "UNFAVORABLE", "10").monthlyBalanceDelta());
		assertEquals(d("300.00"), row(r, "INFLOW", "FAVORABLE", "10").monthlyBalanceDelta());
		assertEquals(d("-200.00"), row(r, "OUTFLOW", "UNFAVORABLE", "10").monthlyBalanceDelta());
		assertEquals(d("-4.00"), row(r, "CAPACITY", "UNFAVORABLE", "10").timeBalanceDelta()); // 40 -> 36
		assertEquals(d("-3.00"), row(r, "REQUIRED_HOURS", "UNFAVORABLE", "10").timeBalanceDelta()); // 30 -> 33
		assertEquals(d("0.00"), row(r, "INFLOW", "UNFAVORABLE", "10").timeBalanceDelta());
	}

	@Test
	void a_sensitivity_step_that_breaks_the_plan_names_the_new_conflict() {
		RiskResult r = RiskAnalyzer.analyze(base(), List.of(d("20")), null, 0, null, TODAY);
		// capacity 40 -> 32: available 27 < 30 required.
		SensitivityRow capacity = row(r, "CAPACITY", "UNFAVORABLE", "20");
		assertEquals(List.of("TIME_DEFICIT"), capacity.newConflictTypes());
		assertEquals(1, capacity.conflictDelta());
	}

	@Test
	void drivers_are_ranked_by_their_worst_unfavorable_impact() {
		RiskResult r = RiskAnalyzer.analyze(base(), List.of(d("10")), null, 0, null, TODAY);
		assertEquals(List.of("INFLOW", "OUTFLOW"), r.moneyDriversByImpact());
		assertEquals(List.of("CAPACITY", "REQUIRED_HOURS"), r.timeDriversByImpact());
	}

	@Test
	void margins_say_how_far_an_input_can_move_before_something_breaks() {
		RiskResult r = RiskAnalyzer.analyze(base(), null, null, 0, null, TODAY);
		assertEquals(d("33.33"), margin(r, "INFLOW_DROP_BEFORE_NEGATIVE_BALANCE").value()); // 1000 / 3000
		assertEquals(d("16.67"), margin(r, "INFLOW_DROP_BEFORE_RESERVE_MISSED").value()); // 500 / 3000
		assertEquals(d("50.00"), margin(r, "OUTFLOW_RISE_BEFORE_NEGATIVE_BALANCE").value()); // 1000 / 2000
		assertEquals(d("5.00"), margin(r, "CAPACITY_LOSS_BEFORE_TIME_DEFICIT").value());
		assertEquals(d("16.67"), margin(r, "EFFORT_GROWTH_BEFORE_TIME_DEFICIT").value()); // 5 / 30
	}

	@Test
	void a_margin_of_a_plan_that_is_already_broken_is_zero_and_one_without_a_base_is_unknown() {
		SimulationModel broken = individual("40", null, "1000", "1500", "0");
		assertEquals(d("0.00"), margin(RiskAnalyzer.analyze(broken, null, null, 0, null, TODAY), "INFLOW_DROP_BEFORE_NEGATIVE_BALANCE").value());
		SimulationModel noIncome = individual("40", null, "0", "0", "0");
		assertNull(margin(RiskAnalyzer.analyze(noIncome, null, null, 0, null, TODAY), "INFLOW_DROP_BEFORE_NEGATIVE_BALANCE").value());
	}

	@Test
	void the_register_weights_only_risks_that_have_a_probability() {
		SimulationModel m = withRisks(base(),
				new RiskFactor("r1", "Client loss", d("0.2"), d("500"), d("0")),
				new RiskFactor("r2", "Rent increase", null, d("300"), d("0")),
				new RiskFactor("r3", "Illness", d("0.1"), d("0"), d("10")));
		var register = RiskAnalyzer.analyze(m, null, null, 0, null, TODAY).register();

		assertEquals(d("100.00"), register.items().get(0).expectedMonthlyImpact()); // 0.2 x 500
		assertNull(register.items().get(1).expectedMonthlyImpact());
		assertTrue(register.items().get(1).note().contains("No probability"));
		assertEquals(d("1.00"), register.items().get(2).expectedWeeklyHoursImpact()); // 0.1 x 10
		assertEquals(d("900.00"), register.expectedMonthlyBalance()); // 1000 - 100
		assertEquals(d("200.00"), register.worstCaseMonthlyBalance()); // 1000 - 500 - 300
		assertEquals(d("4.00"), register.expectedTimeBalance()); // 5 - 1
		assertEquals(d("-5.00"), register.worstCaseTimeBalance()); // 5 - 10
		assertFalse(register.complete());
	}

	@Test
	void without_recorded_risks_there_is_no_register_and_the_result_says_so() {
		RiskResult r = RiskAnalyzer.analyze(base(), null, null, 0, null, TODAY);
		assertNull(r.register());
		assertTrue(r.assumptions().stream().anyMatch(a -> a.contains("No risk factors")));
		assertNull(r.sampling());
	}

	/* ---------- sampling ---------- */

	private static List<UncertainInput> ranges() {
		return List.of(new UncertainInput("MONTHLY_INFLOW", d("2000"), d("3000"), d("3500")),
				new UncertainInput("MONTHLY_OUTFLOW", d("1800"), d("2000"), d("2600")));
	}

	@Test
	void the_same_seed_gives_the_same_result_and_another_seed_gives_another() {
		SamplingResult a = RiskAnalyzer.analyze(base(), null, ranges(), 1000, 7L, TODAY).sampling();
		SamplingResult b = RiskAnalyzer.analyze(base(), null, ranges(), 1000, 7L, TODAY).sampling();
		SamplingResult c = RiskAnalyzer.analyze(base(), null, ranges(), 1000, 8L, TODAY).sampling();
		assertEquals(a, b);
		assertNotEquals(a.monthlyBalance(), c.monthlyBalance());
		assertEquals(7L, a.seed());
	}

	@Test
	void percentiles_are_ordered_and_probabilities_are_proper_fractions() {
		SamplingResult s = RiskAnalyzer.analyze(base(), null, ranges(), 2000, 1L, TODAY).sampling();
		assertTrue(s.monthlyBalance().p10().compareTo(s.monthlyBalance().p50()) <= 0);
		assertTrue(s.monthlyBalance().p50().compareTo(s.monthlyBalance().p90()) <= 0);
		for (BigDecimal p : List.of(s.probabilityBalanceBelowReserve(), s.probabilityTimeDeficit())) {
			assertTrue(p.signum() >= 0 && p.compareTo(BigDecimal.ONE) <= 0, p.toPlainString());
		}
		// Income is at least 2000 and outflow at most 2600, so the balance can never fall below -600 or exceed 1700.
		assertTrue(s.monthlyBalance().p10().compareTo(d("-600")) >= 0);
		assertTrue(s.monthlyBalance().p90().compareTo(d("1700")) <= 0);
		assertEquals(0, s.timeBalance().p10().compareTo(d("5")), "time inputs were not uncertain, so they are constant");
	}

	@Test
	void a_degenerate_range_is_a_constant_and_gives_exact_probabilities() {
		SamplingResult fixed = RiskAnalyzer.analyze(base(), null,
				List.of(new UncertainInput("MONTHLY_INFLOW", d("2400"), d("2400"), d("2400"))), 500, 3L, TODAY).sampling();
		// balance is always 2400 - 2000 = 400 < reserve 500
		assertEquals(d("400.00"), fixed.monthlyBalance().p10());
		assertEquals(d("400.00"), fixed.monthlyBalance().p90());
		assertEquals(d("1.0000"), fixed.probabilityBalanceBelowReserve());
		assertEquals(d("0.0000"), fixed.probabilityTimeDeficit());
	}

	@Test
	void a_time_deficit_probability_follows_the_supplied_range() {
		// available is 35; required is 30 .. 40 with mode 40: deficit when required > 35.
		SamplingResult s = RiskAnalyzer.analyze(base(), null,
				List.of(new UncertainInput("REQUIRED_HOURS", d("30"), d("40"), d("40"))), 4000, 11L, TODAY).sampling();
		// P(required > 35) for triangular(30, 40, 40) = 1 - ((35-30)/(40-30))^2 = 0.75
		assertTrue(s.probabilityTimeDeficit().subtract(d("0.75")).abs().compareTo(d("0.03")) < 0, s.probabilityTimeDeficit().toPlainString());
	}

	@Test
	void the_triangular_draw_has_the_right_center() {
		var rng = java.util.random.RandomGeneratorFactory.of("L64X128MixRandom").create(99L);
		UncertainInput in = new UncertainInput("MONTHLY_INFLOW", d("0"), d("50"), d("100"));
		BigDecimal sum = BigDecimal.ZERO;
		for (int i = 0; i < 5000; i++) {
			BigDecimal x = RiskAnalyzer.draw(rng, in);
			assertTrue(x.signum() >= 0 && x.compareTo(d("100")) <= 0);
			sum = sum.add(x);
		}
		BigDecimal mean = sum.divide(d("5000"), 2, java.math.RoundingMode.HALF_UP);
		assertTrue(mean.subtract(d("50")).abs().compareTo(d("2")) < 0, "mean " + mean);
	}

	@Test
	void sample_counts_are_capped() {
		SamplingResult s = RiskAnalyzer.analyze(base(), null, ranges(), 1_000_000, 1L, TODAY).sampling();
		assertEquals(RiskAnalyzer.MAX_SAMPLES, s.samples());
		assertNotNull(RiskAnalyzer.analyze(base(), null, ranges(), 0, null, TODAY).sampling());
		assertEquals(RiskAnalyzer.DEFAULT_SAMPLES, RiskAnalyzer.analyze(base(), null, ranges(), 0, null, TODAY).sampling().samples());
	}

	@Test
	void invalid_ranges_are_rejected() {
		assertThrows(IllegalArgumentException.class, () -> new UncertainInput("MONTHLY_INFLOW", d("10"), d("5"), d("20")));
		assertThrows(IllegalArgumentException.class, () -> new UncertainInput("MONTHLY_INFLOW", d("-1"), d("5"), d("20")));
		assertThrows(IllegalArgumentException.class, () -> new UncertainInput("NOT_A_DRIVER", d("1"), d("5"), d("20")));
	}
}
