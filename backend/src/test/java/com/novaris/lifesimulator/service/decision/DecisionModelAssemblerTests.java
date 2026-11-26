package com.novaris.lifesimulator.service.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.service.decision.DecisionModelAssembler.Assembled;
import com.novaris.lifesimulator.service.decision.SheetData.Header;
import com.novaris.lifesimulator.service.decision.SheetData.Item;
import com.novaris.lifesimulator.service.decision.SheetData.Value;
import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The only place where what the user recorded meets the engine. Pure: a sheet in memory in, an engine model, what is known
 * about it and the alternatives out. These tests pin down the rule that matters most: a value is known only when the sheet
 * holds it; an unknown or missing value is never turned into a zero.
 */
class DecisionModelAssemblerTests {

	private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
	private static final Header HEADER = new Header(UUID.randomUUID(), UUID.randomUUID(), null, null, null, 1);

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static Value known(String number) {
		return new Value(Value.KNOWN, d(number), null, null, "CONFIRMED", "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Value word(String text) {
		return new Value(Value.KNOWN, null, text, null, "CONFIRMED", "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Value on(LocalDate date) {
		return new Value(Value.KNOWN, null, null, date, "CONFIRMED", "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Value unknown() {
		return new Value(Value.UNKNOWN, null, null, null, null, "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Value notApplicable() {
		return new Value(Value.NOT_APPLICABLE, null, null, null, null, "MANUAL", null, null, 1, Instant.EPOCH);
	}

	private static Item item(String kind, String name, Map<String, Value> fields) {
		return new Item(UUID.randomUUID(), kind, name, fields);
	}

	private static SheetData sheet(Map<String, Value> scalars, Item... items) {
		return new SheetData(HEADER, scalars, List.of(items));
	}

	private static Assembled assemble(SheetData sheet) {
		return DecisionModelAssembler.assemble(sheet, DomainConfiguration.INDIVIDUAL, TODAY);
	}

	private static Map<String, Value> scalars(Object... pairs) {
		Map<String, Value> map = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			map.put((String) pairs[i], (Value) pairs[i + 1]);
		}
		return map;
	}

	/* ====================== scalars ====================== */

	@Test
	void an_empty_sheet_knows_nothing_and_the_engine_model_holds_placeholders_only() {
		Assembled a = assemble(sheet(Map.of()));

		var k = a.known().knowledge();
		assertFalse(k.capacity());
		assertFalse(k.inflow());
		assertFalse(k.outflow());
		assertFalse(k.reserve());
		assertFalse(k.objectivesPresent());
		assertTrue(a.scenarios().isEmpty());
		assertNull(a.horizonMonths());
		assertNull(a.openingBalance());
		assertTrue(a.notes().isEmpty());
	}

	@Test
	void only_a_known_value_is_known_and_an_explicit_zero_is_known() {
		Assembled a = assemble(sheet(scalars("MONTHLY_INFLOW", known("0"), "MONTHLY_OUTFLOW", known("1800"), "WEEKLY_CAPACITY_HOURS", unknown(),
				"RESERVE_TARGET", known("250"))));

		var k = a.known().knowledge();
		assertTrue(k.inflow(), "an explicit zero is a supplied value");
		assertTrue(k.outflow());
		assertFalse(k.capacity(), "UNKNOWN is not known");
		assertTrue(k.reserve());
		assertEquals(d("0.00"), a.known().model().monthlyInflow());
		assertEquals(d("1800.00"), a.known().model().monthlyOutflow());
		assertEquals(d("250.00"), a.known().model().reserveTarget());
	}

	@Test
	void not_applicable_counts_as_a_known_zero_and_the_assumption_is_disclosed() {
		Assembled a = assemble(sheet(scalars("MONTHLY_INFLOW", known("1000"), "MONTHLY_OUTFLOW", notApplicable())));

		assertTrue(a.known().knowledge().outflow());
		assertEquals(d("0.00"), a.known().model().monthlyOutflow());
		assertTrue(a.known().knowledge().assumptions().stream().anyMatch(s -> s.contains("not applicable")), a.known().knowledge().assumptions().toString());
	}

	@Test
	void the_horizon_and_the_opening_balance_are_passed_on_only_when_known() {
		Assembled a = assemble(sheet(scalars("HORIZON_MONTHS", known("24"), "OPENING_BALANCE", known("-300"))));
		assertEquals(24, a.horizonMonths());
		assertEquals(0, d("-300").compareTo(a.openingBalance()));

		Assembled b = assemble(sheet(scalars("HORIZON_MONTHS", unknown(), "OPENING_BALANCE", notApplicable())));
		assertNull(b.horizonMonths());
		assertNull(b.openingBalance(), "not applicable is not a balance of 0");
	}

	/* ====================== items ====================== */

	@Test
	void a_goal_keeps_only_the_hours_and_cost_it_has_and_the_rest_are_unknown_to_the_engine() {
		Item thesis = item("OBJECTIVE", "Thesis", Map.of("HOURS_PER_WEEK", known("10")));
		Item guitar = item("OBJECTIVE", "Guitar", Map.of("COST", known("300"), "HOURS_PER_WEEK", unknown()));
		Item empty = item("OBJECTIVE", "Read more", Map.of());

		Assembled a = assemble(sheet(Map.of(), thesis, guitar, empty));

		var k = a.known().knowledge();
		assertTrue(k.objectivesPresent());
		assertEquals(2, k.objectiveHoursUnknown().size(), "Guitar (unknown) and Read more (never given)");
		assertFalse(k.objectiveHoursUnknown().contains("objective:" + thesis.id()));
		assertEquals(2, k.objectiveCostUnknown().size(), "Thesis and Read more have no cost");
		assertFalse(k.objectiveCostUnknown().contains("objective:" + guitar.id()));
		assertEquals(d("10.00"), a.known().model().requiredHours(), "a lower bound: only the hours that are known are summed");
		assertEquals(d("300.00"), a.known().model().activeObjectiveCost());
	}

	@Test
	void a_completed_goal_is_not_counted_as_missing_anything() {
		Item done = item("OBJECTIVE", "Old goal", Map.of("STATUS", word("COMPLETED")));

		Assembled a = assemble(sheet(Map.of(), done));

		assertFalse(a.known().knowledge().objectivesPresent(), "nothing active remains");
		assertTrue(a.known().knowledge().objectiveHoursUnknown().isEmpty());
		assertTrue(a.known().knowledge().objectiveCostUnknown().isEmpty());
	}

	@Test
	void a_goal_without_a_priority_is_treated_as_medium_and_says_so() {
		Item goal = item("OBJECTIVE", "Thesis", Map.of("HOURS_PER_WEEK", known("5")));

		Assembled a = assemble(sheet(Map.of(), goal));

		assertEquals("MEDIUM", a.known().model().objectives().get(0).priority());
		assertTrue(a.known().knowledge().assumptions().stream().anyMatch(s -> s.contains("MEDIUM")));

		Item high = item("OBJECTIVE", "Thesis", Map.of("HOURS_PER_WEEK", known("5"), "PRIORITY", word("HIGH")));
		assertTrue(assemble(sheet(Map.of(), high)).known().knowledge().assumptions().stream().noneMatch(s -> s.contains("MEDIUM")));
	}

	@Test
	void a_goal_target_date_and_a_prerequisite_by_name_reach_the_engine() {
		Item first = item("OBJECTIVE", "Degree", Map.of("HOURS_PER_WEEK", known("5"), "TARGET_DATE", on(LocalDate.of(2027, 6, 30))));
		Item second = item("OBJECTIVE", "Job search", Map.of("HOURS_PER_WEEK", known("5"), "DEPENDS_ON", word("degree")));

		Assembled a = assemble(sheet(Map.of(), first, second));

		var search = a.known().model().objectives().stream().filter(o -> o.name().equals("Job search")).findFirst().orElseThrow();
		assertEquals(List.of("objective:" + first.id()), search.dependsOn(), "the name is matched without regard to case");
		assertEquals(LocalDate.of(2027, 6, 30), a.known().model().objectives().stream().filter(o -> o.name().equals("Degree")).findFirst().orElseThrow().targetDate());
	}

	@Test
	void a_prerequisite_that_names_no_recorded_goal_is_reported_not_guessed() {
		Item lone = item("OBJECTIVE", "Job search", Map.of("HOURS_PER_WEEK", known("5"), "DEPENDS_ON", word("Degree")));

		Assembled a = assemble(sheet(Map.of(), lone));

		assertTrue(a.known().model().objectives().get(0).dependsOn().isEmpty());
		assertTrue(a.notes().stream().anyMatch(n -> n.contains("no goal with that name")), a.notes().toString());
	}

	@Test
	void a_commitment_counts_only_with_hours_and_is_otherwise_reported() {
		Item gym = item("COMMITMENT", "Gym", Map.of("HOURS_PER_WEEK", known("3")));
		Item vague = item("COMMITMENT", "Volunteering", Map.of());

		Assembled a = assemble(sheet(scalars("WEEKLY_CAPACITY_HOURS", known("40")), gym, vague));

		assertEquals(1, a.known().model().commitments().size());
		assertEquals(d("3.00"), a.known().model().committedHours());
		assertTrue(a.notes().stream().anyMatch(n -> n.contains("Volunteering") && n.contains("no hours yet")), a.notes().toString());
	}

	@Test
	void a_risk_keeps_its_probability_only_when_one_was_given_and_needs_an_impact_to_be_calculated() {
		Item withP = item("RISK", "Rent increase", Map.of("PROBABILITY", known("0.3"), "MONTHLY_IMPACT", known("200")));
		Item noP = item("RISK", "Layoff", Map.of("MONTHLY_IMPACT", known("3000")));
		Item noImpact = item("RISK", "Illness", Map.of("PROBABILITY", known("0.1")));

		Assembled a = assemble(sheet(Map.of(), withP, noP, noImpact));

		var risks = a.known().model().risks();
		assertEquals(2, risks.size());
		assertEquals(d("0.3"), risks.stream().filter(r -> r.name().equals("Rent increase")).findFirst().orElseThrow().probability());
		assertNull(risks.stream().filter(r -> r.name().equals("Layoff")).findFirst().orElseThrow().probability(), "the engine never invents a probability");
		assertTrue(a.notes().stream().anyMatch(n -> n.contains("Illness") && n.contains("no impact figure")), a.notes().toString());
	}

	@Test
	void constraints_and_circumstances_are_context_only_and_never_reach_the_engine() {
		Item rule = item("CONSTRAINT", "Must stay in the city", Map.of("NOTE", word("lease")));
		Item fact = item("CIRCUMSTANCE", "Lease ends in June", Map.of());

		Assembled a = assemble(sheet(Map.of(), rule, fact));

		assertTrue(a.known().model().objectives().isEmpty());
		assertTrue(a.known().model().commitments().isEmpty());
		assertTrue(a.known().model().risks().isEmpty());
		assertTrue(a.scenarios().isEmpty());
	}

	/* ====================== alternatives ====================== */

	@Test
	void an_alternative_becomes_changes_only_from_the_figures_the_user_gave() {
		Item job = item("ALTERNATIVE", "New job", Map.of("NEW_MONTHLY_INFLOW", known("4000"), "ADDED_WEEKLY_HOURS", known("20"), "ONE_TIME_COST", known("500"),
				"START_MONTH", known("2")));

		Assembled a = assemble(sheet(scalars("MONTHLY_INFLOW", known("3000")), job));

		assertEquals(1, a.scenarios().size());
		var changes = a.scenarios().get(0).changes();
		assertEquals(3, changes.size());
		assertEquals(ChangeType.SET_MONTHLY_INFLOW, changes.get(0).type());
		assertEquals(0, d("4000").compareTo(changes.get(0).value()));
		assertEquals(2, changes.get(0).effectiveMonth());
		assertEquals(ChangeType.ADD_COMMITMENT, changes.get(1).type());
		assertEquals(0, d("20").compareTo(changes.get(1).value()));
		assertEquals(ChangeType.ADD_OBJECTIVE, changes.get(2).type(), "a one-time cost is modelled as a cost that falls due in the start month");
		assertEquals(0, d("500").compareTo(changes.get(2).value2()));
		assertEquals(TODAY.plusMonths(2), changes.get(2).date());
	}

	@Test
	void an_alternative_without_figures_is_listed_and_never_simulated() {
		Item stay = item("ALTERNATIVE", "Stay", Map.of());
		Item vague = item("ALTERNATIVE", "Move", Map.of("NEW_MONTHLY_INFLOW", unknown()));

		Assembled a = assemble(sheet(Map.of(), stay, vague));

		assertTrue(a.scenarios().isEmpty());
		assertEquals(2, a.alternativesWithoutFigures().size());
		assertTrue(a.notes().stream().anyMatch(n -> n.contains("No figures are recorded yet for:") && n.contains("Stay") && n.contains("Move")), a.notes().toString());
	}

	@Test
	void an_alternative_that_costs_nothing_to_start_has_no_start_delay_and_no_cost_change() {
		Item raise = item("ALTERNATIVE", "Ask for a raise", Map.of("NEW_MONTHLY_INFLOW", known("3300")));

		Assembled a = assemble(sheet(Map.of(), raise));

		var changes = a.scenarios().get(0).changes();
		assertEquals(1, changes.size());
		assertEquals(0, changes.get(0).effectiveMonth());
	}

	@Test
	void the_name_of_the_model_follows_the_objective_of_the_decision() {
		SheetData named = new SheetData(new Header(UUID.randomUUID(), UUID.randomUUID(), "Take the weekend job?", "MANUAL", "JOB_CHANGE", 3), Map.of(), List.of());

		assertEquals("Take the weekend job?", assemble(named).known().model().name());
		assertEquals("Your decision", assemble(sheet(Map.of())).known().model().name());
	}
}
