package com.novaris.lifesimulator.controller;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.assistant.AssistantRequest;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse;
import com.novaris.lifesimulator.dto.assistant.AssistantStatusResponse;
import com.novaris.lifesimulator.service.AssistantService;

@RestController
@RequestMapping("/api/v1/assistant")
public class AssistantController {

	private final AssistantService service;

	public AssistantController(AssistantService service) {
		this.service = service;
	}

	@GetMapping("/status")
	AssistantStatusResponse status() {
		return service.status();
	}

	@PostMapping("/interpret")
	AssistantResponse interpret(@Valid @RequestBody AssistantRequest request) {
		return service.interpret(request);
	}
}

