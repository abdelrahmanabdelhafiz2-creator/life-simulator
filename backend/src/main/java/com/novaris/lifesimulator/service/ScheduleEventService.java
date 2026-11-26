package com.novaris.lifesimulator.service;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class ScheduleEventService {

	private static final List<String> RECURRENCES = List.of("WEEKLY", "BIWEEKLY", "MONTHLY", "ONCE");
	private static final List<String> EVENT_TYPES = List.of("FIXED", "FLEXIBLE");
	private static final List<String> PRIORITIES = List.of("HIGH", "MEDIUM", "LOW");
	private static final List<String> STATUSES = List.of("SCHEDULED", "COMPLETED", "CANCELLED");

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

	@Transactional(readOnly = true)
	public List<ScheduleEvent> listByOwner() {
		return repository.findByOwner_Id(currentUser.requireUserId()).stream()
				.sorted(Comparator.comparing(ScheduleEvent::getDayOfWeek)
						.thenComparing(ScheduleEvent::getStartTime))
				.toList();
	}

	@Transactional(readOnly = true)
	public List<ScheduleEvent> listFiltered(Short dayOfWeek, String category, LocalDate from, LocalDate to) {
		return listByOwner().stream()
				.filter(e -> dayOfWeek == null || dayOfWeek.equals(e.getDayOfWeek()))
				.filter(e -> category == null || category.isBlank() || category.trim().equalsIgnoreCase(e.getCategory()))
				.filter(e -> matchesDateRange(e, from, to))
				.toList();
	}

	@Transactional(readOnly = true)
	public List<ScheduleEvent> listByOwnerAndDayOfWeek(Short dayOfWeek) {
		return repository.findByOwner_IdAndDayOfWeekOrderByStartTime(currentUser.requireUserId(), dayOfWeek);
	}

	@Transactional(readOnly = true)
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
		existing.setEventDate(request.getEventDate());
		existing.setPriority(request.getPriority());
		existing.setStatus(request.getStatus());
		return repository.save(validate(existing));
	}

	@Transactional
	public void delete(UUID id) {
		repository.delete(findOwned(id));
	}

	private boolean matchesDateRange(ScheduleEvent event, LocalDate from, LocalDate to) {
		if (from == null && to == null) {
			return true;
		}
		if (event.getEventDate() != null) {
			boolean afterFrom = from == null || !event.getEventDate().isBefore(from);
			boolean beforeTo = to == null || !event.getEventDate().isAfter(to);
			return afterFrom && beforeTo;
		}
		// Recurring events without an anchor date match if any date in [from, to] has their dayOfWeek.
		if ("ONCE".equals(event.getRecurrence())) {
			return false;
		}
		LocalDate start = from != null ? from : to;
		LocalDate end = to != null ? to : from.plusDays(6);
		for (LocalDate d = start; !d.isAfter(end) && d.isBefore(start.plusDays(14)); d = d.plusDays(1)) {
			int dow = d.getDayOfWeek().getValue() % 7; // Sunday = 0 .. Saturday = 6
			if (dow == event.getDayOfWeek()) {
				return true;
			}
		}
		return false;
	}

	private ScheduleEvent findOwned(UUID id) {
		UUID userId = currentUser.requireUserId();
		return repository.findById(id)
				.filter(event -> event.getOwner().getId().equals(userId))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "SCHEDULE_EVENT_NOT_FOUND", "Schedule event not found."));
	}

	private ScheduleEvent validate(ScheduleEvent event) {
		if (event.getTitle() == null || event.getTitle().isBlank()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT", "Title is required.");
		}
		event.setTitle(event.getTitle().trim());
		if (event.getCategory() == null || event.getCategory().isBlank()) {
			event.setCategory("Personal");
		} else {
			event.setCategory(event.getCategory().trim());
		}
		if (event.getEventDate() != null && event.getDayOfWeek() == null) {
			event.setDayOfWeek((short) (event.getEventDate().getDayOfWeek().getValue() % 7));
		}
		if (event.getDayOfWeek() == null || event.getDayOfWeek() < 0 || event.getDayOfWeek() > 6) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT",
					"Day of week must be between 0 (Sunday) and 6 (Saturday).");
		}
		if (event.getStartTime() == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT", "Start time is required.");
		}
		if (event.getDurationMinutes() == null || event.getDurationMinutes() < 15 || event.getDurationMinutes() > 1440) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT",
					"Duration must be between 15 and 1440 minutes.");
		}
		if (!RECURRENCES.contains(event.getRecurrence())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT",
					"Recurrence must be WEEKLY, BIWEEKLY, MONTHLY, or ONCE.");
		}
		if (!EVENT_TYPES.contains(event.getEventType())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT",
					"Event type must be FIXED or FLEXIBLE.");
		}
		if (event.getPriority() == null || event.getPriority().isBlank()) {
			event.setPriority("MEDIUM");
		}
		if (!PRIORITIES.contains(event.getPriority())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT",
					"Priority must be HIGH, MEDIUM, or LOW.");
		}
		if (event.getStatus() == null || event.getStatus().isBlank()) {
			event.setStatus("SCHEDULED");
		}
		if (!STATUSES.contains(event.getStatus())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCHEDULE_EVENT",
					"Status must be SCHEDULED, COMPLETED, or CANCELLED.");
		}
		return event;
	}
}
