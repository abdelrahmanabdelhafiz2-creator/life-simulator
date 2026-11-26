package com.novaris.lifesimulator.service;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.entity.User;

/** Builders for pure unit tests. Entities get ids through reflection because they are database-generated. */
final class PlanningTestData {

	private PlanningTestData() {
	}

	static User user(UUID id, String email) {
		User user = new User(email, "$2a$10$hash", "PERSONAL");
		setId(user, id);
		return user;
	}

	static LifeGoal goal(User owner, String title, String priority, String status, String hours, String budget,
			LocalDate targetDate) {
		LifeGoal goal = new LifeGoal();
		setId(goal, UUID.randomUUID());
		goal.setOwner(owner);
		goal.setTitle(title);
		goal.setCategory("Test");
		goal.setPriority(priority);
		goal.setStatus(status);
		goal.setTargetDate(targetDate);
		goal.setRequiredWeeklyHours(hours == null ? null : new BigDecimal(hours));
		goal.setEstimatedBudget(budget == null ? null : new BigDecimal(budget));
		goal.setProgressPercent(BigDecimal.ZERO);
		return goal;
	}

	static LifeGoal goal(User owner, String priority, String status, String hours) {
		return goal(owner, priority + " " + status + " " + hours, priority, status, hours, "0.00", LocalDate.of(2027, 6, 30));
	}

	static ScheduleEvent event(User owner, int day, String start, Integer minutes, String recurrence, String type,
			String status) {
		ScheduleEvent event = new ScheduleEvent();
		setId(event, UUID.randomUUID());
		event.setOwner(owner);
		event.setTitle("Event " + day + " " + start);
		event.setDayOfWeek((short) day);
		event.setStartTime(LocalTime.parse(start));
		event.setDurationMinutes(minutes);
		event.setRecurrence(recurrence);
		event.setEventType(type);
		event.setCategory("Test");
		if (status != null) {
			event.setStatus(status);
		}
		return event;
	}

	static ScheduleEvent event(User owner, int day, String start, int minutes, String recurrence) {
		return event(owner, day, start, minutes, recurrence, "FLEXIBLE", "SCHEDULED");
	}

	static void setId(Object entity, UUID id) {
		try {
			Field field = entity.getClass().getDeclaredField("id");
			field.setAccessible(true);
			field.set(entity, id);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException("Cannot set id on " + entity.getClass(), e);
		}
	}
}
