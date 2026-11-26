package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.novaris.lifesimulator.dto.assistant.AssistantRequest;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

/**
 * The assistant is a deterministic text parser (it calls no external service). These tests pin the input handling that
 * used to misread numbers or fail with a 500. No database is used.
 */
class AssistantParsingTests {

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	/* ---------- amounts ---------- */

	@ParameterizedTest(name = "\"{0}\" -> {1}")
	@CsvSource(delimiter = '|', nullValues = "null", value = {
			"learn guitar 5 hours a week and save $2000 | 2000.00",
			"cut 3 subscriptions saving $50 | 50.00",
			"I want to save 500 within 3 months | 500.00",
			"save 2k for a laptop | 2000.00",
			"save 1,234.5 for a bike | 1234.50",
			"reduce my expenses by 150 | 150.00",
			"buy a laptop for €899.99 in 2 months | 899.99",
			"save $20 and also 7 hours a week | 20.00",
			"study 5 hours | null",
			"raise it by 20% | null",
			"I want to learn Spanish | null",
			"save 99999999999999 | null"
	})
	void extractAmount_picks_the_money_and_ignores_durations(String text, String expected) {
		BigDecimal amount = AssistantService.extractAmount(text);
		if (expected == null) {
			assertNull(amount, "no money amount expected in: " + text);
		}
		else {
			assertEquals(d(expected), amount);
		}
	}

	@Test
	void a_money_marked_amount_beats_an_earlier_bare_number() {
		assertEquals(d("2000.00"), AssistantService.extractAmount("I need 3 laptops, budget $2000"));
	}

	/* ---------- hours and durations ---------- */

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "null", value = {
			"Can I fit a 0.25 hour commitment? | 0.25",
			"gym 2 hrs on monday | 2.00",
			"3h of study | 3.00",
			"3000 hours | null",
			"169 hours | null",
			"168 hours | 168.00",
			"no hours here | null"
	})
	void extractHours_is_exact_and_bounded_to_a_week(String text, String expected) {
		BigDecimal hours = AssistantService.extractHours(text);
		if (expected == null) {
			assertNull(hours);
		}
		else {
			assertEquals(d(expected), hours);
		}
	}

	@ParameterizedTest
	@CsvSource({ "0.10, 15", "0.25, 15", "0.26, 16", "1.5, 90", "8, 480", "24, 1440", "30, 1440", "168, 1440" })
	void durationMinutes_stays_inside_what_the_schedule_accepts(String hours, int expectedMinutes) {
		assertEquals(expectedMinutes, AssistantService.durationMinutes(d(hours)));
	}

	/* ---------- clock times ---------- */

	@ParameterizedTest
	@CsvSource(delimiter = '|', nullValues = "null", value = {
			"class at 9pm | 21:00",
			"class at 12am | 00:00",
			"class at 12pm | 12:00",
			"class from 9:05 | 09:05",
			"class at 17:30 | 17:30",
			"class at 9:75 | null",
			"class at 25 | null",
			"class on monday | null"
	})
	void extractTime_rejects_minutes_that_are_not_real(String text, String expected) {
		assertEquals(expected, AssistantService.extractTime(text));
	}

	/* ---------- target dates ---------- */

	@Test
	void relative_dates_are_resolved_from_today() {
		LocalDate today = LocalDate.now();
		assertEquals(today.plusWeeks(2), AssistantService.extractTargetDate("finish within two weeks"));
		assertEquals(today.plusMonths(3), AssistantService.extractTargetDate("save within 3 months"));
		assertEquals(today.plusYears(100), AssistantService.extractTargetDate("in 100 years"));
		assertEquals(today.plusDays(10), AssistantService.extractTargetDate("in 10 days"));
	}

	@ParameterizedTest
	@CsvSource({
			"in 1000000000 years",
			"within 2147483647 years",
			"within 99999999999 days",
			"in 101 years",
			"within 1201 months",
			"over 5300 weeks",
			"in 36601 days"
	})
	void absurd_horizons_are_ignored_instead_of_overflowing_the_calendar(String text) {
		assertDoesNotThrow(() -> assertNull(AssistantService.extractTargetDate(text)));
	}

	/* ---------- through the service ---------- */

	private AssistantService service(String apiKey) {
		UUID userId = UUID.randomUUID();
		CurrentUserService currentUser = mock(CurrentUserService.class);
		when(currentUser.requireUserId()).thenReturn(userId);
		LifeGoalRepository goals = mock(LifeGoalRepository.class);
		when(goals.findByOwner_Id(userId)).thenReturn(List.of());
		ScheduleEventRepository events = mock(ScheduleEventRepository.class);
		when(events.findByOwner_Id(userId)).thenReturn(List.of());
		BudgetService budget = mock(BudgetService.class);
		when(budget.summary()).thenReturn(new BudgetSummaryResponse(d("3000.00"), d("1800.00"), d("1200.00"), 1, 1));
		when(budget.getUserWeeklyCapacityHours()).thenReturn(d("40.00"));
		return new AssistantService("openai", apiKey, "gpt-4.1-mini", goals, events, budget,
				mock(ConflictDetectionService.class), currentUser);
	}

	@Test
	void a_huge_year_count_no_longer_crashes_the_request() {
		AssistantResponse response = assertDoesNotThrow(
				() -> service("").interpret(new AssistantRequest("I want to save $5000 in 1000000000 years")));
		assertEquals("create-goal", response.intent());
		assertTrue(response.missingFields().contains("Target date"), "the missing date is reported, not hidden");
		assertNull(response.draft().fields().get("targetDate"));
		assertEquals(d("5000.00"), response.draft().fields().get("estimatedBudget"));
	}

	@Test
	void a_goal_draft_takes_the_money_not_the_hours() {
		AssistantResponse response = service("").interpret(
				new AssistantRequest("I want to learn guitar 5 hours a week and save $2000 within 6 months"));
		assertEquals(d("2000.00"), response.draft().fields().get("estimatedBudget"));
		assertEquals(d("5.00"), response.draft().fields().get("requiredWeeklyHours"));
		assertEquals(LocalDate.now().plusMonths(6).toString(), response.draft().fields().get("targetDate"));
	}

	@Test
	void a_what_if_adjusts_the_server_total_exactly_and_never_below_zero() {
		AssistantResponse cut = service("").interpret(new AssistantRequest("What if I reduce expenses by $250.10"));
		assertEquals(d("1549.90"), cut.draft().fields().get("MONTHLY_EXPENSES"));

		AssistantResponse tooMuch = service("").interpret(new AssistantRequest("What if I reduce expenses by $9999"));
		assertEquals(d("0.00"), tooMuch.draft().fields().get("MONTHLY_EXPENSES"));
	}

	@Test
	void an_event_with_a_nonsense_time_asks_for_the_start_time_instead_of_inventing_one() {
		AssistantResponse response = service("").interpret(new AssistantRequest("Add class on monday at 9:75 for 2 hours"));
		assertEquals("create-event", response.intent());
		assertTrue(response.missingFields().contains("Start time"));
		assertEquals(120, response.draft().fields().get("durationMinutes"));
	}

	/* ---------- status text ---------- */

	@Test
	void status_never_claims_an_external_provider_is_used() {
		String withKey = service("sk-test-key").status().message();
		String withoutKey = service("").status().message();

		assertTrue(service("sk-test-key").status().providerConfigured(), "the key presence is still reported");
		assertTrue(withKey.contains("no external AI provider is called"), withKey);
		assertFalse(withKey.contains("sk-test-key"), "the key itself must never appear in a response");
		assertTrue(withoutKey.contains("nothing leaves the server"), withoutKey);
	}
}
