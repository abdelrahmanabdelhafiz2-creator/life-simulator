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

import com.novaris.lifesimulator.dto.goal.GoalDependencyRequest;
import com.novaris.lifesimulator.dto.goal.GoalDependencyResponse;
import com.novaris.lifesimulator.dto.goal.GoalRequest;
import com.novaris.lifesimulator.dto.goal.GoalResponse;
import com.novaris.lifesimulator.dto.goal.MilestoneRequest;
import com.novaris.lifesimulator.dto.goal.MilestoneResponse;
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

	@GetMapping("/{id}/milestones")
	List<MilestoneResponse> listMilestones(@PathVariable UUID id) {
		return service.listMilestones(id);
	}

	@PostMapping("/{id}/milestones")
	@ResponseStatus(HttpStatus.CREATED)
	MilestoneResponse createMilestone(@PathVariable UUID id, @Valid @RequestBody MilestoneRequest request) {
		return service.createMilestone(id, request);
	}

	@PutMapping("/{id}/milestones/{milestoneId}")
	MilestoneResponse updateMilestone(@PathVariable UUID id, @PathVariable UUID milestoneId,
			@Valid @RequestBody MilestoneRequest request) {
		return service.updateMilestone(id, milestoneId, request);
	}

	@DeleteMapping("/{id}/milestones/{milestoneId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteMilestone(@PathVariable UUID id, @PathVariable UUID milestoneId) {
		service.deleteMilestone(id, milestoneId);
	}

	@GetMapping("/{id}/dependencies")
	List<GoalDependencyResponse> listDependencies(@PathVariable UUID id) {
		return service.listDependencies(id);
	}

	@PostMapping("/{id}/dependencies")
	@ResponseStatus(HttpStatus.CREATED)
	GoalDependencyResponse addDependency(@PathVariable UUID id, @Valid @RequestBody GoalDependencyRequest request) {
		return service.addDependency(id, request);
	}

	@DeleteMapping("/{id}/dependencies/{dependencyId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void removeDependency(@PathVariable UUID id, @PathVariable UUID dependencyId) {
		service.removeDependency(id, dependencyId);
	}
}
