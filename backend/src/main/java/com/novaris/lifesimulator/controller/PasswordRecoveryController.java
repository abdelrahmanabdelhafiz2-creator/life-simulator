package com.novaris.lifesimulator.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.recovery.RecoveryStartRequest;
import com.novaris.lifesimulator.dto.recovery.RecoveryStartResponse;
import com.novaris.lifesimulator.dto.recovery.RecoveryVerifyRequest;
import com.novaris.lifesimulator.dto.recovery.RecoveryVerifyResponse;
import com.novaris.lifesimulator.dto.recovery.ResetPasswordRequest;
import com.novaris.lifesimulator.dto.recovery.ResetPasswordResponse;
import com.novaris.lifesimulator.service.PasswordRecoveryService;

@RestController
@RequestMapping("/api/v1/auth/recovery")
public class PasswordRecoveryController {

	private final PasswordRecoveryService service;

	public PasswordRecoveryController(PasswordRecoveryService service) {
		this.service = service;
	}

	@PostMapping("/start")
	RecoveryStartResponse startRecovery(@Valid @RequestBody RecoveryStartRequest request,
			HttpSession session, HttpServletRequest servletRequest) {
		String clientIp = (servletRequest != null) ? servletRequest.getRemoteAddr() : null;
		return service.startRecovery(request, session, clientIp);
	}

	@PostMapping("/verify")
	RecoveryVerifyResponse verifyAnswers(@Valid @RequestBody RecoveryVerifyRequest request,
			HttpSession session, HttpServletRequest servletRequest) {
		String clientIp = (servletRequest != null) ? servletRequest.getRemoteAddr() : null;
		return service.verifyAnswers(request, session, clientIp);
	}

	@PostMapping("/reset-password")
	ResetPasswordResponse resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
		return service.resetPassword(request);
	}
}
