package com.novaris.lifesimulator.service.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.service.decision.DecisionFields.Def;
import com.novaris.lifesimulator.service.decision.DecisionFields.FieldInput;
import com.novaris.lifesimulator.service.decision.DecisionFields.Rejected;
import com.novaris.lifesimulator.service.decision.DecisionFields.Scope;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The catalogue of what a decision sheet can hold, and the rules every value must pass whether it comes from the chat or
 * from the table: type, unit, bounds, allowed words. Nothing outside the catalogue can be stored.
 */
class DecisionFieldsTests {

	private static final DomainConfiguration PERSON = DomainConfiguration.INDIVIDUAL;

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static Def def(Scope scope, String key) {
		return DecisionFields.find(scope, key).orElseThrow();
	}

	private static FieldInput number(String v) {
		return new FieldInput(d(v), null, null);
	}

	@Test
	void every_field_is_listed_once_under_its_own_scope_and_can_be_found_case_insensitively() {
		Set<String> seen = new HashSet<>();
		for (Def d : DecisionFields.all()) {
			assertTrue(seen.add(d.scope() + ":" + d.key()), "listed twice: " + d.scope() + ":" + d.key());
			assertEquals(d, DecisionFields.find(d.scope(), d.key().toLowerCase()).orElseThrow());
			assertFalse(d.label().isBlank());
			assertFalse(d.help().isBlank());
		}
		assertEquals(7, DecisionFields.forScope(Scope.SHEET).size(), "the six planning figures and SAVINGS_TARGET");
		assertTrue(DecisionFields.find(Scope.SHEET, "NOT_A_FIELD").isEmpty());
		assertTrue(DecisionFields.find(Scope.RISK, "HOURS_PER_WEEK").isEmpty(), "a field belongs to one scope: a risk has no weekly hours");
		assertTrue(DecisionFields.find(null, "MONTHLY_INFLOW").isEmpty());
		assertTrue(DecisionFields.find(Scope.SHEET, null).isEmpty());
	}

	@Test
	void an_item_kind_maps_to_its_scope_and_nothing_else_does() {
		assertEquals(Scope.RISK, DecisionFields.scopeOfKind(" risk ").orElseThrow());
		assertEquals(Scope.ALTERNATIVE, DecisionFields.scopeOfKind("ALTERNATIVE").orElseThrow());
		assertTrue(DecisionFields.scopeOfKind("SHEET").isEmpty(), "the sheet itself is not an item kind");
		assertTrue(DecisionFields.scopeOfKind("ADMIN").isEmpty());
		assertTrue(DecisionFields.scopeOfKind(null).isEmpty());
	}

	@Test
	void the_period_of_an_amount_is_converted_in_one_place_with_one_rule() {
		assertEquals(d("100"), DecisionFields.toMonthly(d("100"), null));
		assertEquals(d("100"), DecisionFields.toMonthly(d("100"), "MONTH"));
		assertEquals(d("433.33"), DecisionFields.toMonthly(d("100"), "week"), "weekly x 52 / 12");
		assertEquals(d("100.00"), DecisionFields.toMonthly(d("1200"), "YEAR"), "yearly / 12");
		assertEquals(d("1300.00"), DecisionFields.toMonthly(d("300"), "WEEK"));
		assertThrows(Rejected.class, () -> DecisionFields.toMonthly(d("1"), "FORTNIGHT"));
	}

	@Test
	void money_is_stored_at_two_decimals_and_a_probability_at_four() {
		assertEquals(d("1234.57"), DecisionFields.validate(def(Scope.SHEET, "MONTHLY_INFLOW"), number("1234.567"), PERSON).number());
		assertEquals(d("0.3333"), DecisionFields.validate(def(Scope.RISK, "PROBABILITY"), number("0.33333"), PERSON).number());
		assertEquals(d("0.00"), DecisionFields.validate(def(Scope.SHEET, "MONTHLY_OUTFLOW"), number("0"), PERSON).number(), "an explicit zero is a valid value");
	}

	@Test
	void numbers_outside_their_bounds_are_refused_with_a_reason() {
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "MONTHLY_INFLOW"), number("-1"), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "MONTHLY_INFLOW"), number("1000000000000"), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.RISK, "PROBABILITY"), number("1.01"), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.RISK, "PROBABILITY"), number("-0.1"), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.OBJECTIVE, "PROGRESS_PERCENT"), number("101"), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "HORIZON_MONTHS"), number("61"), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "HORIZON_MONTHS"), number("0"), PERSON));
		Rejected whole = assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "HORIZON_MONTHS"), number("2.5"), PERSON));
		assertTrue(whole.getMessage().contains("whole number"), whole.getMessage());
		assertEquals(d("-5000.00"), DecisionFields.validate(def(Scope.SHEET, "OPENING_BALANCE"), number("-5000"), PERSON).number(), "a balance may be negative");
	}

	@Test
	void weekly_hours_cannot_exceed_what_the_subject_can_have() {
		Def hours = def(Scope.SHEET, "WEEKLY_CAPACITY_HOURS");
		assertEquals(d("168.00"), DecisionFields.validate(hours, number("168"), PERSON).number());
		assertThrows(Rejected.class, () -> DecisionFields.validate(hours, number("168.01"), PERSON), "a person has 168 hours in a week");
		assertEquals(d("4000.00"), DecisionFields.validate(hours, number("4000"), DomainConfiguration.COMPANY).number(), "a company's team can have more");
		assertThrows(Rejected.class, () -> DecisionFields.validate(hours, number("-1"), DomainConfiguration.COMPANY));
	}

	@Test
	void a_number_field_needs_a_number_and_a_date_field_needs_a_sensible_date() {
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "MONTHLY_INFLOW"), new FieldInput(null, "lots", null), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(def(Scope.SHEET, "MONTHLY_INFLOW"), null, PERSON));
		Def date = def(Scope.OBJECTIVE, "TARGET_DATE");
		assertEquals(LocalDate.of(2027, 6, 30), DecisionFields.validate(date, new FieldInput(null, null, LocalDate.of(2027, 6, 30)), PERSON).date());
		assertThrows(Rejected.class, () -> DecisionFields.validate(date, new FieldInput(null, null, LocalDate.of(1900, 1, 1)), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(date, new FieldInput(null, null, LocalDate.of(2500, 1, 1)), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(date, new FieldInput(d("20270630"), null, null), PERSON));
	}

	@Test
	void a_word_field_accepts_only_its_allowed_words_in_a_normal_form() {
		Def priority = def(Scope.OBJECTIVE, "PRIORITY");
		assertEquals("HIGH", DecisionFields.validate(priority, new FieldInput(null, " high ", null), PERSON).text());
		assertThrows(Rejected.class, () -> DecisionFields.validate(priority, new FieldInput(null, "URGENT", null), PERSON));
		Def status = def(Scope.OBJECTIVE, "STATUS");
		assertEquals("IN_PROGRESS", DecisionFields.validate(status, new FieldInput(null, "in progress", null), PERSON).text());
		assertThrows(Rejected.class, () -> DecisionFields.validate(status, new FieldInput(null, "DONE", null), PERSON));
	}

	@Test
	void free_text_is_cleaned_and_bounded() {
		Def note = def(Scope.CONSTRAINT, "NOTE");
		assertEquals("Must stay in this city", DecisionFields.validate(note, new FieldInput(null, "  Must\tstay\nin   this city ", null), PERSON).text());
		assertThrows(Rejected.class, () -> DecisionFields.validate(note, new FieldInput(null, "   ", null), PERSON));
		assertThrows(Rejected.class, () -> DecisionFields.validate(note, new FieldInput(null, "x".repeat(501), null), PERSON));
		assertEquals(500, DecisionFields.validate(note, new FieldInput(null, "x".repeat(500), null), PERSON).text().length());
		Def depends = def(Scope.OBJECTIVE, "DEPENDS_ON");
		assertThrows(Rejected.class, () -> DecisionFields.validate(depends, new FieldInput(null, "x".repeat(201), null), PERSON));
	}

	@Test
	void a_field_that_means_money_per_month_says_so_so_other_periods_can_be_converted() {
		assertTrue(def(Scope.SHEET, "MONTHLY_INFLOW").isMoneyPerMonth());
		assertTrue(def(Scope.RISK, "MONTHLY_IMPACT").isMoneyPerMonth());
		assertFalse(def(Scope.OBJECTIVE, "COST").isMoneyPerMonth(), "a one-time cost has no period");
		assertFalse(def(Scope.OBJECTIVE, "HOURS_PER_WEEK").isMoneyPerMonth());
		assertNull(def(Scope.OBJECTIVE, "COST").allowed());
	}
}
