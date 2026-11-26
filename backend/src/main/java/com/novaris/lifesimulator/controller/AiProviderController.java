package com.novaris.lifesimulator.controller;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ModelListResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.PersonalProviderRequest;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.PersonalProviderResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ProviderDraftRequest;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.ProviderTestResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.StatusResponse;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.SystemProviderRequest;
import com.novaris.lifesimulator.dto.ai.AiProviderDtos.SystemProviderResponse;
import com.novaris.lifesimulator.service.ai.AiSettingsService;

/**
 * The two AI provider configuration areas. {@code /ai/system} is controlled by the platform administrator,
 * {@code /ai/personal} belongs to the signed-in account. API keys are accepted but never returned.
 */
@RestController
@RequestMapping("/api/v1/ai")
public class AiProviderController {

	private final AiSettingsService service;

	public AiProviderController(AiSettingsService service) {
		this.service = service;
	}

	@GetMapping("/status")
	StatusResponse status() {
		return service.status();
	}

	@PostMapping("/test")
	ProviderTestResponse testSelected() {
		return service.testSelected();
	}

	@GetMapping("/system")
	SystemProviderResponse system() {
		return service.systemProvider();
	}

	@PutMapping("/system")
	SystemProviderResponse updateSystem(@Valid @RequestBody SystemProviderRequest request) {
		return service.updateSystem(request);
	}

	@DeleteMapping("/system")
	SystemProviderResponse resetSystem() {
		return service.resetSystem();
	}

	@PostMapping("/system/test")
	ProviderTestResponse testSystem(@Valid @RequestBody(required = false) ProviderDraftRequest draft) {
		return service.testSystem(draft);
	}

	@PostMapping("/system/models")
	ModelListResponse systemModels(@Valid @RequestBody(required = false) ProviderDraftRequest draft) {
		return service.systemModels(draft);
	}

	@GetMapping("/personal")
	PersonalProviderResponse personal() {
		return service.personalProvider();
	}

	@PutMapping("/personal")
	PersonalProviderResponse updatePersonal(@Valid @RequestBody PersonalProviderRequest request) {
		return service.updatePersonal(request);
	}

	@DeleteMapping("/personal")
	PersonalProviderResponse deletePersonal() {
		return service.deletePersonal();
	}

	@PostMapping("/personal/test")
	ProviderTestResponse testPersonal(@Valid @RequestBody(required = false) ProviderDraftRequest draft) {
		return service.testPersonal(draft);
	}

	@PostMapping("/personal/models")
	ModelListResponse personalModels(@Valid @RequestBody(required = false) ProviderDraftRequest draft) {
		return service.personalModels(draft);
	}
}
