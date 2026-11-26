package com.novaris.lifesimulator.service.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;
import com.novaris.lifesimulator.service.agent.ExtractionParser.ParsedExtraction;
import com.novaris.lifesimulator.service.decision.DecisionFields.Scope;
import com.novaris.lifesimulator.service.decision.ProposedChange;
import com.novaris.lifesimulator.service.decision.ProposedChange.Action;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The rules that stop a language model from putting words in the user's mouth. The extraction answer is parsed strictly,
 * then every change is checked against the catalogue and against what the user actually wrote: a figure the user never
 * stated, a guess labelled as an assumption, an unknown field or an invented date is refused and reported, never saved.
 * Pure unit tests: no database and no AI.
 */
class ExtractionGroundingTests {

	private final ExtractionParser parser = new ExtractionParser();
	private final ExtractionService service = new ExtractionService(null, null, null, null, parser, null, null, Clock.systemUTC(),
			mock(PlatformTransactionManager.class));

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static String doc(String... changes) {
		return "{\"schemaVersion\":\"1.0\",\"changes\":[" + String.join(",", changes) + "]}";
	}

	private static String change(String scope, String item, String field, String action, String value, String period, String certainty, boolean correction) {
		return "{\"scope\":\"" + scope + "\",\"item\":" + (item == null ? "null" : "\"" + item + "\"") + ",\"field\":" + (field == null ? "null" : "\"" + field + "\"")
				+ ",\"action\":\"" + action + "\",\"value\":" + value + ",\"period\":" + (period == null ? "null" : "\"" + period + "\"") + ",\"certainty\":\""
				+ certainty + "\",\"isCorrection\":" + correction + ",\"evidence\":\"quote\"}";
	}

	private static String sheet(String field, String value) {
		return change("SHEET", null, field, "SET", value, "MONTH", "CONFIRMED", false);
	}

	private record Converted(List<ProposedChange> changes, List<String> rejected) {
	}

	private Converted convert(String json, String... userMessages) {
		ParsedExtraction parsed = parser.parse(json);
		List<String> rejected = new ArrayList<>();
		List<ProposedChange> changes = service.convert(parsed, List.of(userMessages), DomainConfiguration.INDIVIDUAL, rejected);
		return new Converted(changes, rejected);
	}

	/* ====================== parsing ====================== */

	@Test
	void a_well_formed_extraction_is_read_with_all_its_parts() {
		ParsedExtraction p = parser.parse("{\"schemaVersion\":\"1.0\",\"objective\":\"Take the job?\",\"decisionType\":\"JOB_CHANGE\",\"changes\":["
				+ sheet("MONTHLY_INFLOW", "3200") + "],\"ambiguities\":[\"a decent salary\"],\"openQuestions\":[\"What is the rent?\"]}");

		assertEquals("Take the job?", p.objective());
		assertEquals("JOB_CHANGE", p.decisionType());
		assertEquals(1, p.changes().size());
		assertEquals("MONTHLY_INFLOW", p.changes().get(0).field());
		assertEquals(List.of("a decent salary"), p.ambiguities());
		assertEquals(List.of("What is the rent?"), p.openQuestions());
		assertTrue(p.problems().isEmpty());
	}

	@Test
	void an_answer_inside_a_code_fence_or_with_prose_around_it_is_still_the_same_object() {
		String json = doc(sheet("MONTHLY_INFLOW", "3200"));
		assertEquals(1, parser.parse("```json\n" + json + "\n```").changes().size());
		assertEquals(1, parser.parse("Here is the extraction:\n" + json + "\nHope that helps.").changes().size());
	}

	@Test
	void an_answer_that_is_not_the_versioned_object_is_refused_as_a_whole() {
		assertThrows(AgentOutputException.class, () -> parser.parse("I could not find anything."));
		assertThrows(AgentOutputException.class, () -> parser.parse("[]"));
		assertThrows(AgentOutputException.class, () -> parser.parse("{\"changes\":[]}"), "no schemaVersion");
		assertThrows(AgentOutputException.class, () -> parser.parse("{\"schemaVersion\":\"2.0\",\"changes\":[]}"));
		assertThrows(AgentOutputException.class, () -> parser.parse("{\"schemaVersion\":1.0,\"changes\":[]}"), "the version is a string");
		assertThrows(AgentOutputException.class, () -> parser.parse("{\"schemaVersion\":\"1.0\",\"changes\":{\"a\":1}}"));
	}

	@Test
	void at_most_forty_changes_are_read() {
		List<String> many = new ArrayList<>();
		for (int i = 0; i < 41; i++) {
			many.add(sheet("MONTHLY_INFLOW", "1"));
		}
		assertThrows(AgentOutputException.class, () -> parser.parse(doc(many.toArray(String[]::new))));
		assertEquals(40, parser.parse(doc(many.subList(0, 40).toArray(String[]::new))).changes().size());
	}

	@Test
	void unknown_keys_are_reported_and_ignored_and_a_broken_change_is_skipped_not_fatal() {
		ParsedExtraction p = parser.parse("{\"schemaVersion\":\"1.0\",\"sql\":\"DROP TABLE users\",\"changes\":[\"not an object\",{\"scope\":\"SHEET\"},"
				+ "{\"scope\":\"SHEET\",\"action\":\"SET\",\"field\":\"MONTHLY_INFLOW\",\"value\":3200,\"shell\":\"rm -rf\"}]}");

		assertEquals(1, p.changes().size(), "only the usable change remains");
		assertEquals(4, p.problems().size(), p.problems().toString());
		assertTrue(p.problems().stream().anyMatch(s -> s.contains("\"sql\"")));
		assertTrue(p.problems().stream().anyMatch(s -> s.contains("\"shell\"")));
	}

	@Test
	void a_correction_flag_counts_only_when_it_is_really_true() {
		ParsedExtraction p = parser.parse(doc(change("SHEET", null, "MONTHLY_INFLOW", "SET", "3500", "MONTH", "CONFIRMED", true))
				.replace("]}", ",{\"scope\":\"SHEET\",\"action\":\"SET\",\"field\":\"MONTHLY_OUTFLOW\",\"value\":1,\"isCorrection\":\"yes\"}]}"));

		assertTrue(p.changes().get(0).correction());
		assertFalse(p.changes().get(1).correction(), "the text \"yes\" is not the value true");
	}

	@Test
	void the_objective_may_be_text_or_an_object_with_a_value_and_is_bounded() {
		assertEquals("Move abroad?", parser.parse("{\"schemaVersion\":\"1.0\",\"objective\":{\"value\":\"Move abroad?\"},\"changes\":[]}").objective());
		assertNull(parser.parse("{\"schemaVersion\":\"1.0\",\"objective\":\"   \",\"changes\":[]}").objective());
		assertNull(parser.parse("{\"schemaVersion\":\"1.0\",\"objective\":42,\"changes\":[]}").objective());
		assertEquals(2000, parser.parse("{\"schemaVersion\":\"1.0\",\"objective\":\"" + "x".repeat(3000) + "\",\"changes\":[]}").objective().length());
	}

	/* ====================== grounding in the user's own words ====================== */

	@Test
	void a_figure_written_with_digits_is_the_users_own() {
		Converted c = convert(doc(sheet("MONTHLY_INFLOW", "3200")), "I earn 3200 a month");

		assertEquals(1, c.changes().size());
		assertEquals(d("3200"), c.changes().get(0).value().number());
		assertEquals(Action.SET, c.changes().get(0).action());
		assertEquals("quote", c.changes().get(0).evidence());
		assertTrue(c.rejected().isEmpty());
	}

	@Test
	void thousands_separators_k_suffixes_and_number_words_all_count_as_stated() {
		assertEquals(1, convert(doc(sheet("MONTHLY_INFLOW", "1200")), "I earn 1,200 a month").changes().size());
		assertEquals(1, convert(doc(sheet("OPENING_BALANCE", "2000")), "I have about 2k saved").changes().size());
		assertEquals(1, convert(doc(sheet("OPENING_BALANCE", "3000000")), "I have 3 million").changes().size());
		assertEquals(1, convert(doc(sheet("MONTHLY_INFLOW", "\"3200\"")), "I earn 3200 a month").changes().size(), "a number sent as text is read as a number");
		Converted words = convert(doc(change("COMMITMENT", "Gym", "HOURS_PER_WEEK", "SET", "3", null, "CONFIRMED", false)), "three hours at the gym");
		assertEquals(d("3"), words.changes().get(0).value().number());
	}

	@Test
	void a_figure_the_user_never_wrote_is_refused_and_the_reason_names_it() {
		Converted c = convert(doc(sheet("MONTHLY_INFLOW", "3200")), "I have a job");

		assertTrue(c.changes().isEmpty());
		assertEquals(1, c.rejected().size());
		assertTrue(c.rejected().get(0).contains("3200"), c.rejected().get(0));
		assertTrue(c.rejected().get(0).contains("does not appear in what you wrote"), c.rejected().get(0));
	}

	@Test
	void a_figure_may_come_from_an_earlier_message_of_the_conversation() {
		Converted c = convert(doc(sheet("MONTHLY_INFLOW", "3200")), "I earn 3200 a month", "and what do you think?");

		assertEquals(1, c.changes().size());
	}

	@Test
	void a_zero_needs_a_zero_word_or_the_digit_in_the_users_words() {
		assertTrue(convert(doc(sheet("MONTHLY_OUTFLOW", "0")), "I pay some rent").changes().isEmpty(), "no zero word: an unknown is not a zero");
		for (String said : new String[] { "I have no expenses", "none", "zero spending", "nothing", "0 expenses", "it is free", "I live without paying rent" }) {
			assertEquals(1, convert(doc(sheet("MONTHLY_OUTFLOW", "0")), said).changes().size(), said);
		}
		assertEquals(d("0"), convert(doc(sheet("MONTHLY_OUTFLOW", "0")), "no expenses").changes().get(0).value().number());
	}

	@Test
	void a_negative_figure_is_grounded_by_the_amount_the_user_wrote() {
		assertEquals(1, convert(doc(sheet("OPENING_BALANCE", "-500")), "I am 500 in debt").changes().size(), "a debt is a negative opening balance");
		Converted c = convert(doc(sheet("OPENING_BALANCE", "-700")), "I am 500 in debt");
		assertTrue(c.changes().isEmpty());
	}

	@Test
	void a_probability_may_be_stated_as_a_percentage() {
		Converted c = convert(doc(change("RISK", "Rent increase", "PROBABILITY", "SET", "0.3", null, "CONFIRMED", false)), "There is a 30% chance my rent goes up");
		assertEquals(1, c.changes().size());
		assertTrue(convert(doc(change("RISK", "Rent increase", "PROBABILITY", "SET", "0.3", null, "CONFIRMED", false)), "my rent might go up").changes().isEmpty());
		assertTrue(convert(doc(change("RISK", "Rent increase", "PROBABILITY", "SET", "0.3", null, "CONFIRMED", false)), "my rent might go up 7 percent").changes().isEmpty(),
				"a percentage of something else is not the probability");
	}

	@Test
	void groundedNumber_is_exactly_the_digits_the_words_and_the_zero_rule() {
		var inflow = com.novaris.lifesimulator.service.decision.DecisionFields.find(Scope.SHEET, "MONTHLY_INFLOW").orElseThrow();
		var numbers = NumberText.numbers("I earn 3200 a month and save two thousand", true);
		assertTrue(ExtractionService.groundedNumber(d("3200"), inflow, numbers, "I earn 3200 a month"));
		assertTrue(ExtractionService.groundedNumber(d("3200.00"), inflow, numbers, "I earn 3200 a month"), "scale does not matter");
		assertTrue(ExtractionService.groundedNumber(d("-3200"), inflow, numbers, "I earn 3200 a month"));
		assertFalse(ExtractionService.groundedNumber(d("3201"), inflow, numbers, "I earn 3200 a month"));
		assertFalse(ExtractionService.groundedNumber(BigDecimal.ZERO, inflow, numbers, "I earn 3200 a month"));
		assertTrue(ExtractionService.groundedNumber(BigDecimal.ZERO, inflow, numbers, "I earn nothing"));
	}

	/* ====================== the catalogue and the certainty ====================== */

	@Test
	void a_guess_by_the_model_is_never_accepted_whatever_it_is_called() {
		for (String certainty : new String[] { "ASSUMPTION", "PREFERENCE", "GUESS", "assumed" }) {
			Converted c = convert(doc(change("SHEET", null, "MONTHLY_INFLOW", "SET", "3200", "MONTH", certainty, false)), "I earn 3200 a month");
			assertTrue(c.changes().isEmpty(), certainty);
			assertTrue(c.rejected().get(0).contains("not"), c.rejected().get(0));
		}
		assertEquals("ESTIMATE", convert(doc(change("SHEET", null, "MONTHLY_INFLOW", "SET", "3200", "MONTH", "estimate", false)), "about 3200").changes().get(0).certainty());
	}

	@Test
	void a_missing_certainty_means_the_user_stated_it_plainly() {
		String json = "{\"schemaVersion\":\"1.0\",\"changes\":[{\"scope\":\"SHEET\",\"field\":\"MONTHLY_INFLOW\",\"action\":\"SET\",\"value\":3200,\"period\":\"MONTH\"}]}";
		assertEquals("CONFIRMED", convert(json, "I earn 3200 a month").changes().get(0).certainty());
	}

	@Test
	void an_unknown_scope_field_or_action_is_refused_with_a_reason_and_nothing_else_is_affected() {
		Converted c = convert(doc(
				change("ADMIN", null, "MONTHLY_INFLOW", "SET", "3200", "MONTH", "CONFIRMED", false),
				change("SHEET", null, "SALARY_BONUS", "SET", "3200", "MONTH", "CONFIRMED", false),
				change("SHEET", null, "MONTHLY_INFLOW", "EXECUTE", "3200", "MONTH", "CONFIRMED", false),
				change("RISK", "Layoff", "MONTHLY_INFLOW", "SET", "3200", "MONTH", "CONFIRMED", false),
				sheet("MONTHLY_OUTFLOW", "1800")), "I earn 3200 and spend 1800");

		assertEquals(1, c.changes().size(), "the one valid change is still applied");
		assertEquals("MONTHLY_OUTFLOW", c.changes().get(0).field());
		assertEquals(4, c.rejected().size(), c.rejected().toString());
	}

	@Test
	void an_item_needs_a_name_and_only_an_item_can_be_added_or_removed() {
		Converted c = convert(doc(
				change("COMMITMENT", null, "HOURS_PER_WEEK", "SET", "3", null, "CONFIRMED", false),
				change("SHEET", null, null, "ADD_ITEM", "null", null, "CONFIRMED", false),
				change("SHEET", null, null, "REMOVE_ITEM", "null", null, "CONFIRMED", true),
				change("RISK", "Layoff", null, "ADD_ITEM", "null", null, "CONFIRMED", false),
				change("COMMITMENT", "Gym", null, "REMOVE_ITEM", "null", null, "CONFIRMED", true)), "3 hours at the gym");

		assertEquals(2, c.changes().size());
		assertEquals(Action.ADD_ITEM, c.changes().get(0).action());
		assertEquals(Scope.RISK, c.changes().get(0).scope());
		assertEquals(Action.REMOVE_ITEM, c.changes().get(1).action());
		assertTrue(c.changes().get(1).correction());
		assertEquals(3, c.rejected().size());
	}

	@Test
	void a_value_of_the_wrong_kind_is_refused() {
		assertTrue(convert(doc(sheet("MONTHLY_INFLOW", "\"a lot\"")), "I earn a lot").changes().isEmpty());
		assertTrue(convert(doc(sheet("MONTHLY_INFLOW", "null")), "I earn 3200").changes().isEmpty());
		assertTrue(convert(doc(change("OBJECTIVE", "Thesis", "PRIORITY", "SET", "5", null, "CONFIRMED", false)), "5 hours").changes().isEmpty(), "a priority is a word");
		assertTrue(convert(doc(change("OBJECTIVE", "Thesis", "PRIORITY", "SET", "\"URGENT\"", null, "CONFIRMED", false)), "urgent").changes().size() == 1,
				"the word itself is passed on; the catalogue decides later whether it is allowed");
	}

	@Test
	void marking_unknown_or_not_applicable_carries_no_value_and_needs_no_number() {
		Converted c = convert(doc(change("OBJECTIVE", "Thesis", "COST", "MARK_UNKNOWN", "null", null, "CONFIRMED", false),
				change("SHEET", null, "RESERVE_TARGET", "MARK_NOT_APPLICABLE", "null", null, "CONFIRMED", false)), "I do not know the cost and I do not save");

		assertEquals(2, c.changes().size());
		assertNull(c.changes().get(0).value());
		assertEquals(Action.MARK_UNKNOWN, c.changes().get(0).action());
		assertEquals(Action.MARK_NOT_APPLICABLE, c.changes().get(1).action());
	}

	/* ====================== dates ====================== */

	@Test
	void a_date_needs_a_day_month_or_year_in_the_users_words_and_the_right_format() {
		String date = change("OBJECTIVE", "Guitar", "TARGET_DATE", "SET", "\"2027-06-30\"", null, "CONFIRMED", false);
		assertTrue(convert(doc(date), "I want to learn guitar").changes().isEmpty(), "no date was stated");
		assertEquals(1, convert(doc(date), "by June").changes().size());
		assertEquals(1, convert(doc(date), "by 2027").changes().size());
		assertEquals(1, convert(doc(date), "by 30/06").changes().size());
		assertTrue(convert(doc(change("OBJECTIVE", "Guitar", "TARGET_DATE", "SET", "\"next summer\"", null, "CONFIRMED", false)), "by June 2027").changes().isEmpty(),
				"a date must be written YYYY-MM-DD");
	}

	/* ====================== periods ====================== */

	@Test
	void a_weekly_or_yearly_amount_is_converted_by_code_and_a_monthly_one_is_left_alone() {
		assertEquals(d("433.33"), convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "100", "WEEK", "CONFIRMED", false)), "100 a week").changes().get(0).value().number());
		assertEquals(d("100.00"), convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "1200", "YEAR", "CONFIRMED", false)), "1200 a year").changes().get(0).value().number());
		assertEquals(d("1800"), convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "1800", "MONTH", "CONFIRMED", false)), "1800 a month").changes().get(0).value().number());
		// Strict period guard: an amount with no stated period is refused, never defaulted to monthly (English and Arabic).
		Converted missingPeriod = convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "1800", null, "CONFIRMED", false)), "I spend 1800");
		assertTrue(missingPeriod.changes().isEmpty(), "an amount without a stated period is refused instead of defaulted to monthly");
		assertTrue(missingPeriod.rejected().get(0).contains("period"), missingPeriod.rejected().get(0));
		Converted arabicNoPeriod = convert(doc(change("SHEET", null, "MONTHLY_INFLOW", "SET", "100", null, "CONFIRMED", false)), "أنا بقبض 100 دولار");
		assertTrue(arabicNoPeriod.changes().isEmpty(), "«أنا بقبض 100 دولار» states no period, so nothing is saved");
		assertEquals(d("100"), convert(doc(change("SHEET", null, "MONTHLY_INFLOW", "SET", "100", "MONTH", "CONFIRMED", false)), "بقبض 100 دولار في الشهر").changes().get(0).value().number());
		// Eastern Arabic digits are the user's own number: ١٥٠٠ grounds 1500.
		assertEquals(d("1500"), convert(doc(change("SHEET", null, "MONTHLY_INFLOW", "SET", "1500", "MONTH", "CONFIRMED", false)), "راتبي ١٥٠٠ دولار في الشهر").changes().get(0).value().number());
		// An explicit Arabic zero is a value and needs no period.
		assertEquals(d("0"), convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "0", null, "CONFIRMED", false)), "معنديش مصاريف").changes().get(0).value().number());
		Converted bad = convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "100", "FORTNIGHT", "CONFIRMED", false)), "100 a fortnight");
		assertTrue(bad.changes().isEmpty());
		assertTrue(bad.rejected().get(0).contains("MONTH, WEEK or YEAR"), bad.rejected().get(0));
	}

	@Test
	void a_period_never_changes_a_figure_that_is_not_a_monthly_amount() {
		Converted c = convert(doc(change("COMMITMENT", "Gym", "HOURS_PER_WEEK", "SET", "3", "YEAR", "CONFIRMED", false)), "3 hours");

		assertEquals(d("3"), c.changes().get(0).value().number(), "hours per week are not divided by twelve");
	}

	@Test
	void a_period_given_in_lower_case_is_understood() {
		assertEquals(d("433.33"), convert(doc(change("SHEET", null, "MONTHLY_OUTFLOW", "SET", "100", "week", "CONFIRMED", false)), "100 a week").changes().get(0).value().number());
	}
}
