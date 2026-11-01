package com.novaris.lifesimulator.service;

import java.util.List;
import java.util.UUID;

import jakarta.transaction.Transactional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class ScheduleEventService {

	private final ScheduleEventRepository repository;
	private final CurrentUserService currentUser;

	public ScheduleEventService(ScheduleEventRepository repository, CurrentUserService currentUser) {
		this.repository = repository;
		this.currentUser = currentUser;
	}

	@Transactional
	public ScheduleEvent create(ScheduleEvent request) {
		request.setOwner(currentUser.requireUser());
		return repository.save(validate(request));
	}

	public List<ScheduleEvent> listByOwner() {
		return repository.findByOwner_Id(currentUser.requireUserId());
	}

	public List<ScheduleEvent> listByOwnerAndDayOfWeek(Short dayOfWeek) {
		return repository.findByOwner_IdAndDayOfWeekOrderByStartTime(currentUser.requireUserId(), dayOfWeek);
	}

	public ScheduleEvent get(UUID id) {
		return findOwned(id);
	}

	@Transactional
	public ScheduleEvent update(UUID id, ScheduleEvent request) {
		ScheduleEvent existing = findOwned(id);
		existing.setTitle(request.getTitle());
		existing.setDayOfWeek(request.getDayOfWeek());
		existing.setStartTime(request.getStartTime());
		existing.setDurationMinutes(request.getDurationMinutes());
		existing.setRecurrence(request.getRecurrence());
		existing.setEventType(request.getEventType());
		existing.setCategory(request.getCategory());
		return repository.save(validate(existing));
	}

	@Transactional
	public void delete(UUID id) {
		repository.delete(findOwned(id));
	}

	private ScheduleEvent findOwned(UUID id) {
		return repository.findById(id)
				.filter(event -> event.getOwner().getId().equals(currentUser.requireUserId()))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCHEDULE_EVENT_NOT_FOUND", "Schedule event not found."));
	}

	private ScheduleEvent validate(ScheduleEvent event) {
		if (event.getDayOfWeek() == null || event.getDayOfWeek() < 0 || event.getDayOfWeek() > 6) {
			throw new IllegalArgumentException("Day of week must be between 0 (Sunday) and 6 (Saturday)");
		}
		if (event.getStartTime() == null) {
			throw new IllegalArgumentException("Start time is required");
		}
		if (event.getDurationMinutes() == null || event.getDurationMinutes() < 15 || event.getDurationMinutes() > 1440) {
			throw new IllegalArgumentException("Duration must be between 15 and 1440 minutes");
		}
		if (!List.of("WEEKLY", "BIWEEKLY", "MONTHLY", "ONCE").contains(event.getRecurrence())) {
			throw new IllegalArgumentException("Recurrence must be WEEKLY, BIWEEKLY, MONTHLY, or ONCE");
		}
		if (!List.of("FIXED", "FLEXIBLE").contains(event.getEventType())) {
			throw new IllegalArgumentException("Event type must be FIXED or FLEXIBLE");
		}
		return event;
	}
}
