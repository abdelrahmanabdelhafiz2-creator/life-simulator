package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.repository.ExpenseEntryRepository;
import com.novaris.lifesimulator.repository.GoalDependencyRepository;
import com.novaris.lifesimulator.repository.IncomeEntryRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScenarioModificationRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.repository.WhatIfScenarioRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

/**
 * The real services are wired by Spring (constructor injection, the analysis executor qualifier and
 * @Transactional proxies) over mocked repositories, without a database or JPA. This catches wiring and proxy
 * problems that plain unit tests cannot, for example a public method on a proxied service returning a nested type.
 */
class PlanningServicesWiringTests {

	private static final UUID USER_ID = UUID.randomUUID();
	private static final User OWNER = PlanningTestData.user(USER_ID, "wiring@example.test");

	@Configuration
	@EnableTransactionManagement
	static class TestConfig {

		@Bean
		PlatformTransactionManager transactionManager() {
			return mock(PlatformTransactionManager.class);
		}

		@Bean(name = "analysisExecutorService", destroyMethod = "shutdownNow")
		ExecutorService analysisExecutorService() {
			return Executors.newFixedThreadPool(2);
		}

		@Bean
		CurrentUserService currentUserService() {
			CurrentUserService current = mock(CurrentUserService.class);
			when(current.requireUserId()).thenReturn(USER_ID);
			when(current.requireUser()).thenReturn(OWNER);
			return current;
		}

		@Bean
		ScheduleEventRepository scheduleEventRepository() {
			ScheduleEventRepository repository = mock(ScheduleEventRepository.class);
			when(repository.findByOwner_Id(USER_ID)).thenReturn(List.of());
			return repository;
		}

		@Bean
		LifeGoalRepository lifeGoalRepository() {
			LifeGoalRepository repository = mock(LifeGoalRepository.class);
			when(repository.findByOwner_Id(USER_ID)).thenReturn(List.of(
					PlanningTestData.goal(OWNER, "HIGH", "IN_PROGRESS", "10.00"),
					PlanningTestData.goal(OWNER, "MEDIUM", "PLANNING", "2.60")));
			return repository;
		}

		@Bean
		GoalDependencyRepository goalDependencyRepository() {
			GoalDependencyRepository repository = mock(GoalDependencyRepository.class);
			when(repository.findAllByOwnerId(USER_ID)).thenReturn(List.of());
			return repository;
		}

		@Bean
		IncomeEntryRepository incomeEntryRepository() {
			IncomeEntryRepository repository = mock(IncomeEntryRepository.class);
			when(repository.findByOwner_Id(USER_ID)).thenReturn(List.of());
			return repository;
		}

		@Bean
		ExpenseEntryRepository expenseEntryRepository() {
			ExpenseEntryRepository repository = mock(ExpenseEntryRepository.class);
			when(repository.findByOwner_Id(USER_ID)).thenReturn(List.of());
			return repository;
		}

		@Bean
		UserPreferencesRepository userPreferencesRepository() {
			UserPreferencesRepository repository = mock(UserPreferencesRepository.class);
			when(repository.findByUserId(USER_ID)).thenReturn(Optional.of(
					new UserPreferences(OWNER, "light", "English", true, new BigDecimal("12.90"), BigDecimal.ZERO)));
			return repository;
		}

		@Bean
		WhatIfScenarioRepository whatIfScenarioRepository() {
			return mock(WhatIfScenarioRepository.class);
		}

		@Bean
		ScenarioModificationRepository scenarioModificationRepository() {
			return mock(ScenarioModificationRepository.class);
		}

		@Bean
		BudgetService budgetService(IncomeEntryRepository income, ExpenseEntryRepository expenses,
				UserPreferencesRepository preferences, CurrentUserService current) {
			return new BudgetService(income, expenses, preferences, current);
		}

		@Bean
		ConflictDetectionService conflictDetectionService(ScheduleEventRepository schedule, LifeGoalRepository goals,
				GoalDependencyRepository dependencies, BudgetService budget, CurrentUserService current,
				@org.springframework.beans.factory.annotation.Qualifier("analysisExecutorService") ExecutorService executor) {
			return new ConflictDetectionService(schedule, goals, dependencies, budget, current, executor);
		}

		@Bean
		WhatIfScenarioService whatIfScenarioService(WhatIfScenarioRepository scenarios,
				ScenarioModificationRepository modifications, ConflictDetectionService conflicts, CurrentUserService current) {
			return new WhatIfScenarioService(scenarios, modifications, conflicts, current);
		}
	}

	@Test
	void services_work_through_their_transactional_proxies_and_give_the_fx_ls01_answer() {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(TestConfig.class)) {
			WhatIfScenarioService scenarios = context.getBean(WhatIfScenarioService.class);
			ConflictDetectionService conflicts = context.getBean(ConflictDetectionService.class);
			assertTrue(AopUtils.isAopProxy(scenarios), "WhatIfScenarioService should be proxied for @Transactional");
			assertTrue(AopUtils.isAopProxy(conflicts), "ConflictDetectionService should be proxied for @Transactional");

			ScenarioEvaluationResponse baseline = scenarios.evaluateAdHoc(Map.of(), LocalDate.of(2026, 11, 8));
			assertEquals(0, new BigDecimal("12.90").compareTo(baseline.baseline().availableWeeklyHours()));
			assertEquals(0, new BigDecimal("12.60").compareTo(baseline.baseline().requiredGoalHours()));
			assertEquals(0, new BigDecimal("0.30").compareTo(baseline.baseline().weeklyTimeBalance()));
			assertEquals(List.of(), baseline.baselineConflicts());

			// The Conflict Center path (through the proxy as well) agrees with the evaluation baseline.
			assertEquals(List.of(), conflicts.detectConflicts(null));

			ScenarioEvaluationResponse tight = scenarios.evaluateAdHoc(
					Map.of("AVAILABLE_WEEKLY_HOURS", new BigDecimal("12.00")), LocalDate.of(2026, 11, 8));
			assertEquals(List.of("TIME_DEFICIT"), tight.addedConflicts().stream().map(c -> c.type()).toList());
		}
	}
}
