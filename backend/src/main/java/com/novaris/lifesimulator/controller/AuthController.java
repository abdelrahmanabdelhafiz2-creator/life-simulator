package com.novaris.lifesimulator.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.auth.AuthResponse;
import com.novaris.lifesimulator.dto.auth.ChangePasswordRequest;
import com.novaris.lifesimulator.dto.auth.ChangePasswordResponse;
import com.novaris.lifesimulator.dto.auth.LoginRequest;
import com.novaris.lifesimulator.dto.auth.RegisterRequest;
import com.novaris.lifesimulator.service.AuthService;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

	private final AuthService authService;

	public AuthController(AuthService authService) {
		this.authService = authService;
	}

	@PostMapping("/register")
	ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
		AuthResponse response = authService.register(request);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	@PostMapping("/login")
	AuthResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest,
			HttpServletResponse servletResponse) {
		return authService.login(request, servletRequest, servletResponse);
	}

	@GetMapping("/csrf")
	ResponseEntity<Void> csrf(CsrfToken token) {
		token.getToken();
		return ResponseEntity.noContent().build();
	}
	
	@PostMapping("/logout")
	ResponseEntity<Void> logout(HttpServletRequest request) {
		authService.logout();
		if (request.getSession(false) != null) {
			request.getSession(false).invalidate();
		}
		SecurityContextHolder.clearContext();
		return ResponseEntity.noContent().build();
	}
	
	@PostMapping("/change-password")
	ChangePasswordResponse changePassword(@Valid @RequestBody ChangePasswordRequest request) {
		return authService.changePassword(request.currentPassword(), request.newPassword());
	}
	
}