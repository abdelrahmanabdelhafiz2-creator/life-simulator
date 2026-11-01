package com.novaris.lifesimulator.controller;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.conflict.ConflictDetectionRequest;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.service.ConflictDetectionService;

@RestController
@RequestMapping("/api/v1/conflicts")
public class ConflictDetectionController {

	private final ConflictDetectionService service;

	public ConflictDetectionController(ConflictDetectionService service) {
		this.service = service;
	}

	@GetMapping
	List<ConflictResponse> listConflicts(@RequestParam(required = false) String type) {
		List<ConflictResponse> allConflicts = service.detectConflicts(null);
		return type == null ? allConflicts : 
			allConflicts.stream().filter(c -> type.equals(c.type())).toList();
	}

	@PostMapping("/detect")
	List<ConflictResponse> detectConflicts(@Valid @RequestBody(required = false) ConflictDetectionRequest request) {
		return service.detectConflicts(request);
	}
}