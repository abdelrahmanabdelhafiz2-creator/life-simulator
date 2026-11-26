package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.dto.assistant.AssistantRequest;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

/** The deterministic assistant must quote the same time figures as every other view. No database is used. */
class AssistantCapacityTextTests {

	private AssistantResponse ask(String capacity, List<com.novaris.lifesimulator.entity.LifeGoal> goals, String message) {
		UUID userId = UUID.randomUUID();
		CurrentUserService currentUser = mock(CurrentUserService.class);
		when(currentUser.requireUserId()).thenReturn(userId);
		LifeGoalRepository goalRepository = mock(LifeGoalRepository.class);
		when(goalRepository.findByOwner_Id(userId)).thenReturn(goals);
		ScheduleEventRepository scheduleRepository = mock(ScheduleEventRepository.class);
		when(scheduleRepository.findByOwner_Id(userId)).thenReturn(List.of());
		BudgetService budgetService = mock(BudgetService.class);
		when(budgetService.summary()).thenReturn(new BudgetSummaryResponse(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0));
		when(budgetService.getUserWeeklyCapacityHours()).thenReturn(new BigDecimal(capacity));
		AssistantService assistant = new AssistantService("openai", "", "gpt-4.1-mini", goalRepository,
				scheduleRepository, budgetService, mock(ConflictDetectionService.class), currentUser);
		return assistant.interpret(new AssistantRequest(message));
	}

	private com.novaris.lifesimulator.entity.LifeGoal goal(String priority, String status, String hours) {
		return PlanningTestData.goal(PlanningTestData.user(UUID.randomUUID(), "g@example.test"), priority, status, hours);
	}

	@Test
	void fx_ls01_capacity_answer_uses_exact_hours() {
		AssistantResponse response = ask("12.90", List.of(goal("HIGH", "IN_PROGRESS", "10.00"), goal("MEDIUM", "PLANNING", "2.60")),
				"Can I fit a 3 hour commitment this week?");
		List<String> lines = response.analysis().lines();
		assertEquals("Available weekly time after commitments: 12.90 h (0.00 h committed of 12.90 h capacity).", lines.get(0));
		assertEquals("Active goals require 12.6 h/week, leaving a weekly time balance of 0.30 h.", lines.get(1));
		assertEquals("A 3 h commitment causes a weekly deficit of 2.70 h.", lines.get(2));
	}

	@Test
	void a_small_commitment_that_fits_reports_the_exact_remainder() {
		AssistantResponse response = ask("12.90", List.of(goal("HIGH", "IN_PROGRESS", "10.00"), goal("MEDIUM", "PLANNING", "2.60")),
				"Can I fit a 0.25 hour commitment this week?");
		assertEquals("A 0.25 h commitment fits with 0.05 h/week remaining.", response.analysis().lines().get(2));
	}

	@Test
	void fractional_goal_hours_are_not_truncated_in_the_answer() {
		AssistantResponse response = ask("10.00", List.of(goal("LOW", "PLANNING", "0.90"), goal("LOW", "PLANNING", "0.90")),
				"Can I fit another hour of free time?");
		assertEquals("Active goals require 1.8 h/week, leaving a weekly time balance of 8.20 h.", response.analysis().lines().get(1));
	}
}
