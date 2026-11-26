package com.novaris.lifesimulator.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.decision.DecisionDtos.AccuracyResponse;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecideRequest;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionDetail;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionRequest;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.DecisionResponse;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.OutcomeRequest;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.OutcomeResponse;
import com.novaris.lifesimulator.service.DecisionHistoryService;

/** Decision records, the decision taken, observed outcomes and how accurate past plans were. Private to the account. */
@RestController
@RequestMapping("/api/v1/decisions")
public class DecisionController {

	private final DecisionHistoryService service;

	public DecisionController(DecisionHistoryService service) {
		this.service = service;
	}

	@GetMapping
	List<DecisionResponse> list() {
		return service.list();
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	DecisionResponse create(@Valid @RequestBody DecisionRequest request) {
		return service.create(request);
	}

	@GetMapping("/accuracy")
	AccuracyResponse accuracy() {
		return service.accuracy();
	}

	@GetMapping("/{id}")
	DecisionDetail detail(@PathVariable UUID id) {
		return service.detail(id);
	}

	@PostMapping("/{id}/decide")
	DecisionResponse decide(@PathVariable UUID id, @Valid @RequestBody DecideRequest request) {
		return service.decide(id, request);
	}

	@PostMapping("/{id}/review")
	DecisionResponse review(@PathVariable UUID id) {
		return service.review(id);
	}

	@PostMapping("/{id}/archive")
	DecisionResponse archive(@PathVariable UUID id) {
		return service.archive(id);
	}

	@PostMapping("/{id}/outcomes")
	@ResponseStatus(HttpStatus.CREATED)
	OutcomeResponse recordOutcome(@PathVariable UUID id, @Valid @RequestBody OutcomeRequest request) {
		return service.recordOutcome(id, request);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		service.delete(id);
	}
}
