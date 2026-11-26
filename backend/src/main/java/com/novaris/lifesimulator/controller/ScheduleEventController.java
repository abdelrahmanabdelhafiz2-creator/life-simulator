package com.novaris.lifesimulator.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.schedule.ScheduleEventRequest;
import com.novaris.lifesimulator.dto.schedule.ScheduleEventResponse;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.service.ScheduleEventService;

@RestController
@RequestMapping("/api/v1/schedule-events")
public class ScheduleEventController {

	private final ScheduleEventService service;

	public ScheduleEventController(ScheduleEventService service) {
		this.service = service;
	}

	@GetMapping
	List<ScheduleEventResponse> listByOwner(
			@RequestParam(required = false) Short dayOfWeek,
			@RequestParam(required = false) String category,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return service.listFiltered(dayOfWeek, category, from, to).stream().map(this::toResponse).toList();
	}

	@GetMapping("/{id}")
	ScheduleEventResponse get(@PathVariable UUID id) {
		return toResponse(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ScheduleEventResponse create(@Valid @RequestBody ScheduleEventRequest request) {
		return toResponse(service.create(fromRequest(request)));
	}

	@PutMapping("/{id}")
	ScheduleEventResponse update(@PathVariable UUID id, @Valid @RequestBody ScheduleEventRequest request) {
		return toResponse(service.update(id, fromRequest(request)));
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		service.delete(id);
	}

	private ScheduleEvent fromRequest(ScheduleEventRequest request) {
		ScheduleEvent event = new ScheduleEvent();
		event.setTitle(request.title());
		event.setDayOfWeek(request.dayOfWeek());
		event.setStartTime(request.startTime());
		event.setDurationMinutes(request.durationMinutes());
		event.setRecurrence(request.recurrence());
		event.setEventType(request.eventType());
		event.setCategory(request.category());
		event.setEventDate(request.eventDate());
		event.setPriority(request.priority() == null ? "MEDIUM" : request.priority());
		event.setStatus(request.status() == null ? "SCHEDULED" : request.status());
		return event;
	}

	private ScheduleEventResponse toResponse(ScheduleEvent event) {
		return new ScheduleEventResponse(
				event.getId(),
				event.getTitle(),
				event.getDayOfWeek(),
				event.getStartTime(),
				event.getDurationMinutes(),
				event.getRecurrence(),
				event.getEventType(),
				event.getCategory(),
				event.getEventDate(),
				event.getPriority(),
				event.getStatus(),
				event.getCreatedAt(),
				event.getUpdatedAt());
	}
}
