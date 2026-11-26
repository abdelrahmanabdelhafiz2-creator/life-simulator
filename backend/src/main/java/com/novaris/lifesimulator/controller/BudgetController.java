package com.novaris.lifesimulator.controller;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.service.BudgetService;

@RestController
@RequestMapping("/api/v1/budget")
public class BudgetController {

	private final BudgetService service;

	public BudgetController(BudgetService service) {
		this.service = service;
	}

	@GetMapping("/summary")
	BudgetSummaryResponse summary(
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return service.summary(from, to);
	}
}
