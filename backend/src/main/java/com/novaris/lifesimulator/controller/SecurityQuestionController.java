package com.novaris.lifesimulator.controller;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsRequest;
import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsResponse;
import com.novaris.lifesimulator.dto.recovery.RecoveryStartResponse.SecurityQuestion;
import com.novaris.lifesimulator.service.SecurityQuestionService;

import java.util.List;

@RestController
@RequestMapping("/api/v1/security-questions")
public class SecurityQuestionController {

	private final SecurityQuestionService service;

	public SecurityQuestionController(SecurityQuestionService service) {
		this.service = service;
	}

	@PostMapping
	SaveSecurityQuestionsResponse saveQuestions(@Valid @RequestBody SaveSecurityQuestionsRequest request) {
		return service.saveQuestions(request);
	}

	@GetMapping
	List<SecurityQuestion> getQuestions() {
		return service.getQuestions();
	}
}