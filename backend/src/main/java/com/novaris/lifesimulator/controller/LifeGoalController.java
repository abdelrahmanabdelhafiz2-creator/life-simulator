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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.goal.GoalRequest;
import com.novaris.lifesimulator.dto.goal.GoalResponse;
import com.novaris.lifesimulator.service.LifeGoalService;

@RestController
@RequestMapping("/api/v1/goals")
public class LifeGoalController {

	private final LifeGoalService service;

	public LifeGoalController(LifeGoalService service) {
		this.service = service;
	}

	@GetMapping
	List<GoalResponse> list(@RequestParam(required = false) String status) {
		return service.list(status);
	}

	@GetMapping("/{id}")
	GoalResponse get(@PathVariable UUID id) {
		return service.get(id);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	GoalResponse create(@Valid @RequestBody GoalRequest request) {
		return service.create(request);
	}

	@PutMapping("/{id}")
	GoalResponse update(@PathVariable UUID id, @Valid @RequestBody GoalRequest request) {
		return service.update(id, request);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@PathVariable UUID id) {
		service.delete(id);
	}
}
