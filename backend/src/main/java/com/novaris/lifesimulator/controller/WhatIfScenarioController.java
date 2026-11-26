package com.novaris.lifesimulator.controller;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationRequest;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioModificationRequest;
import com.novaris.lifesimulator.dto.scenario.ScenarioModificationResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioRequest;
import com.novaris.lifesimulator.dto.scenario.ScenarioResponse;
import com.novaris.lifesimulator.entity.ScenarioModification;
import com.novaris.lifesimulator.entity.WhatIfScenario;
import com.novaris.lifesimulator.service.WhatIfScenarioService;

@RestController
@RequestMapping("/api/v1/scenarios")
public class WhatIfScenarioController {

	private final WhatIfScenarioService service;

	public WhatIfScenarioController(WhatIfScenarioService service) {
		this.service = service;
	}

	@GetMapping
	List<ScenarioResponse> listByOwner() {
		return service.listByOwner().stream().map(this::toResponse).toList();
	}

	@GetMapping("/{id}")
	ScenarioResponse get(@PathVariable UUID id) {
		return toResponse(service.get(id));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	ScenarioResponse create(@Valid @RequestBody ScenarioRequest request) {
		return toResponse(service.create(request.name(), request.modifications()));
	}

	@PutMapping("/{id}")
	ScenarioResponse update(@PathVariable UUID id, @Valid @RequestBody ScenarioRequest request) {
		return toResponse(service.update(id, request.name(), request.modifications()));
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		service.delete(id);
	}

	/**
	 * Stateless evaluation of unsaved (or edited) values for the authenticated user. An empty or missing body
	 * evaluates the stored plan only. Nothing is written.
	 */
	@PostMapping("/evaluate")
	ScenarioEvaluationResponse evaluateAdHoc(@Valid @RequestBody(required = false) ScenarioEvaluationRequest request) {
		if (request == null) {
			return service.evaluateAdHoc(null, null);
		}
		return service.evaluateAdHoc(request.modifications(), request.analysisDate());
	}

	@PostMapping("/{id}/modifications")
	@ResponseStatus(HttpStatus.CREATED)
	ScenarioModificationResponse addModification(@PathVariable UUID id,
			@Valid @RequestBody ScenarioModificationRequest request) {
		ScenarioModification modification = service.addModification(id, request.fieldName(), request.newValue());
		return toModificationResponse(modification);
	}

	@DeleteMapping("/{id}/modifications/{fieldName}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteModification(@PathVariable UUID id, @PathVariable String fieldName) {
		service.deleteModification(id, fieldName);
	}

	@GetMapping("/{id}/modifications")
	List<ScenarioModificationResponse> getModifications(@PathVariable UUID id) {
		return service.getModifications(id).stream().map(this::toModificationResponse).toList();
	}

	@GetMapping("/{id}/evaluate")
	ScenarioEvaluationResponse evaluate(@PathVariable UUID id) {
		return service.evaluate(id);
	}

	private ScenarioResponse toResponse(WhatIfScenario scenario) {
		return new ScenarioResponse(
				scenario.getId(),
				scenario.getName(),
				scenario.getModifications().stream().map(this::toModificationResponse).toList(),
				scenario.getCreatedAt(),
				scenario.getUpdatedAt());
	}

	private ScenarioModificationResponse toModificationResponse(ScenarioModification modification) {
		return new ScenarioModificationResponse(
				modification.getId(),
				modification.getScenario().getId(),
				modification.getFieldName(),
				modification.getNumericValue());
	}
}
