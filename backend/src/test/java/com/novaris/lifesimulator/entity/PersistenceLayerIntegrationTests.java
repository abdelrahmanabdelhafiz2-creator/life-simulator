package com.novaris.lifesimulator.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.net.InetAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class PersistenceLayerIntegrationTests {

	private static final String TEST_PASSWORD_HASH = "$2a$10$not-a-real-password-hash-for-testing-only";
	private static final String TEST_ANSWER_HASH = "$2a$10$not-a-real-answer-hash-for-testing-only";

	@PersistenceContext
	private EntityManager entityManager;

	private final ObjectMapper objectMapper = new ObjectMapper();

	@Test
	@Transactional
	void persistsAllEntityMappingsAndRollsBack() throws Exception {
		User user = new User();
		user.setEmail("persistence-" + UUID.randomUUID() + "@example.test");
		user.setPasswordHash(TEST_PASSWORD_HASH);
		user.setAccountType("PERSONAL");
		entityManager.persist(user);
		entityManager.flush();

		UserProfile profile = new UserProfile(user, "Persistence Test");
		profile.setPlanningFocus("Testing");
		entityManager.persist(profile);

		UserPreferences preferences = new UserPreferences(user, "light", "English", true,
				new BigDecimal("40.00"), new BigDecimal("1000.00"));
		entityManager.persist(preferences);

		LifeGoal goal = new LifeGoal();
		goal.setOwner(user);
		goal.setTitle("Persistence goal");
		goal.setCategory("Testing");
		goal.setPriority("HIGH");
		goal.setTargetDate(LocalDate.of(2030, 1, 1));
		goal.setRequiredWeeklyHours(new BigDecimal("5.00"));
		goal.setEstimatedBudget(new BigDecimal("100.00"));
		goal.setStatus("PLANNING");
		goal.setProgressPercent(new BigDecimal("0.00"));
		entityManager.persist(goal);

		ScheduleEvent event = new ScheduleEvent();
		event.setOwner(user);
		event.setTitle("Persistence event");
		event.setDayOfWeek((short) 1);
		event.setStartTime(LocalTime.of(9, 0));
		event.setDurationMinutes(60);
		event.setRecurrence("WEEKLY");
		event.setEventType("FIXED");
		event.setCategory("Personal");
		entityManager.persist(event);

		IncomeEntry income = new IncomeEntry();
		income.setOwner(user);
		income.setTitle("Test income");
		income.setAmount(new BigDecimal("100.00"));
		income.setFrequency("MONTHLY");
		income.setCategory("Other");
		entityManager.persist(income);

		ExpenseEntry expense = new ExpenseEntry();
		expense.setOwner(user);
		expense.setTitle("Test expense");
		expense.setAmount(new BigDecimal("25.00"));
		expense.setFrequency("MONTHLY");
		expense.setCategory("Other");
		entityManager.persist(expense);

		WhatIfScenario scenario = new WhatIfScenario();
		scenario.setOwner(user);
		scenario.setName("Persistence scenario");
		entityManager.persist(scenario);
		entityManager.flush();

		ScenarioModification modification = new ScenarioModification();
		modification.setScenario(scenario);
		modification.setFieldName("MONTHLY_INCOME");
		modification.setNumericValue(new BigDecimal("200.00"));
		entityManager.persist(modification);

		UserSecurityQuestion question = new UserSecurityQuestion();
		question.setUser(user);
		question.setQuestionNumber((short) 1);
		question.setQuestionId("test-question");
		question.setAnswerHash(TEST_ANSWER_HASH);
		entityManager.persist(question);

		JsonNode metadata = objectMapper.readTree("{\"source\":\"integration-test\"}");
		AuditLog auditLog = new AuditLog();
		auditLog.setUser(user);
		auditLog.setEventType("TEST_EVENT");
		auditLog.setIpAddress(InetAddress.getByName("2001:db8::1"));
		auditLog.setMetadata(metadata);
		entityManager.persist(auditLog);
		entityManager.flush();

		assertNotNull(user.getId());
		assertNotNull(profile.getUserId());
		assertEquals(user.getId(), profile.getUserId());
		assertNotNull(goal.getCreatedAt());
		assertNotNull(goal.getUpdatedAt());
		assertNotNull(auditLog.getCreatedAt());

		entityManager.clear();
		AuditLog reloadedAudit = entityManager.find(AuditLog.class, auditLog.getId());
		assertNotNull(reloadedAudit);
		assertEquals(InetAddress.getByName("2001:db8::1"), reloadedAudit.getIpAddress());
		assertEquals(metadata, reloadedAudit.getMetadata());

		Instant beforeUpdate = entityManager.find(User.class, user.getId()).getUpdatedAt();
		assertNotNull(beforeUpdate);
		assertNull(entityManager.find(User.class, user.getId()).getDeletedAt());
	}
}
