package com.novaris.lifesimulator.controller;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.user.PreferencesRequest;
import com.novaris.lifesimulator.dto.user.PreferencesResponse;
import com.novaris.lifesimulator.dto.user.ProfileResponse;
import com.novaris.lifesimulator.dto.user.ProfileUpdateRequest;
import com.novaris.lifesimulator.service.UserService;

@RestController
@RequestMapping("/api/v1/users/me")
public class UserController {

	private final UserService service;

	public UserController(UserService service) {
		this.service = service;
	}

	@GetMapping
	ProfileResponse profile() {
		return service.profile();
	}

	@PutMapping
	ProfileResponse updateProfile(@Valid @RequestBody ProfileUpdateRequest request) {
		return service.updateProfile(request);
	}

	@GetMapping("/preferences")
	PreferencesResponse preferences() {
		return service.preferences();
	}

	@PutMapping("/preferences")
	PreferencesResponse updatePreferences(@Valid @RequestBody PreferencesRequest request) {
		return service.updatePreferences(request);
	}
}
