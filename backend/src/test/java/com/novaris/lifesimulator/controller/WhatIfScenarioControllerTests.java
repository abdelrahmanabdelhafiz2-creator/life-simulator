package com.novaris.lifesimulator.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.Deltas;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.Metrics;
import com.novaris.lifesimulator.dto.scenario.ScenarioEvaluationResponse.ScenarioIssue;
import com.novaris.lifesimulator.entity.ScenarioModification;
import com.novaris.lifesimulator.entity.WhatIfScenario;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.exception.GlobalExceptionHandler;
import com.novaris.lifesimulator.service.WhatIfScenarioService;

/**
 * HTTP contract of the scenario endpoints with the service mocked. This checks request binding, validation,
 * error format and JSON shape without Spring Security or a database; authentication and CSRF are covered by the
 * (database-backed) integration tests that run against the full application.
 */
class WhatIfScenarioControllerTests {

	private static final String EVALUATE = "/api/v1/scenarios/evaluate";

	private WhatIfScenarioService service;
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		service = mock(WhatIfScenarioService.class);
		mvc = MockMvcBuilders.standaloneSetup(new WhatIfScenarioController(service))
				.setControllerAdvice(new GlobalExceptionHandler())
				.build();
	}

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private static Metrics metrics(String balance) {
		return new Metrics(d("12.90"), d("0.00"), d("12.90"), d("12.60"), d(balance), d("10.00"),
				d("0.00"), d("0.00"), d("0.00"), d("0.00"), d("0.00"), d("0.00"), 0);
	}

	private static ScenarioEvaluationResponse sample(List<ScenarioIssue> issues) {
		Deltas zero = new Deltas(d("0.00"), d("0.00"), d("0.00"), d("0.00"), d("0.00"), d("0.00"), d("0.00"), 0);
		return new ScenarioEvaluationResponse(null, null, LocalDate.of(2026, 11, 8), metrics("0.30"), metrics("0.30"),
				zero, List.of(), List.of(), List.of(), List.of(), issues);
	}

	@Test
	void an_empty_body_evaluates_the_baseline() throws Exception {
		when(service.evaluateAdHoc(null, null)).thenReturn(sample(List.of()));
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.scenarioId").doesNotExist())
				.andExpect(jsonPath("$.analysisDate").value("2026-11-08"))
				.andExpect(jsonPath("$.baseline.weeklyTimeBalance").value(0.3))
				.andExpect(jsonPath("$.baseline.availableWeeklyHours").value(12.9))
				.andExpect(jsonPath("$.baseline.requiredGoalHours").value(12.6))
				.andExpect(jsonPath("$.issues").isEmpty());
		verify(service).evaluateAdHoc(null, null);
	}

	@Test
	void an_empty_json_object_is_also_a_baseline_request() throws Exception {
		when(service.evaluateAdHoc(null, null)).thenReturn(sample(List.of()));
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isOk());
		verify(service).evaluateAdHoc(null, null);
	}

	@Test
	void modifications_reach_the_service_as_exact_decimals_with_the_analysis_date() throws Exception {
		when(service.evaluateAdHoc(any(), any())).thenReturn(sample(List.of(new ScenarioIssue(
				"SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY", "WARNING", List.of("REQUIRED_GOAL_HOURS"), "message"))));
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON)
				.content("{\"modifications\":{\"MONTHLY_INCOME\":1000.10,\"AVAILABLE_WEEKLY_HOURS\":10.5,"
						+ "\"MONTHLY_EXPENSES\":1234.56},\"analysisDate\":\"2026-11-08\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.issues[0].code").value("SCENARIO_REQUIRED_BELOW_HIGH_PRIORITY"))
				.andExpect(jsonPath("$.issues[0].severity").value("WARNING"))
				.andExpect(jsonPath("$.issues[0].fields[0]").value("REQUIRED_GOAL_HOURS"));

		@SuppressWarnings("unchecked")
		ArgumentCaptor<Map<String, BigDecimal>> captor = ArgumentCaptor.forClass(Map.class);
		verify(service).evaluateAdHoc(captor.capture(), eq(LocalDate.of(2026, 11, 8)));
		assertEquals(d("1000.10"), captor.getValue().get("MONTHLY_INCOME"));
		assertEquals(d("1234.56"), captor.getValue().get("MONTHLY_EXPENSES"));
		assertEquals(0, d("10.5").compareTo(captor.getValue().get("AVAILABLE_WEEKLY_HOURS")));
	}

	@Test
	void out_of_range_values_are_rejected_before_the_service_is_called() throws Exception {
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON)
				.content("{\"modifications\":{\"MONTHLY_INCOME\":-1}}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON)
				.content("{\"modifications\":{\"MONTHLY_INCOME\":10000000000.00}}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verify(service, never()).evaluateAdHoc(any(), any());
	}

	@Test
	void malformed_json_is_a_bad_request() throws Exception {
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON).content("{\"modifications\":"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	@Test
	void service_validation_errors_keep_the_problem_detail_format() throws Exception {
		doThrow(new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCENARIO_FIELD", "Field must be AVAILABLE_WEEKLY_HOURS."))
				.when(service).evaluateAdHoc(any(), any());
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON)
				.content("{\"modifications\":{\"BOGUS\":1.00}}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_SCENARIO_FIELD"))
				.andExpect(jsonPath("$.detail").value("Field must be AVAILABLE_WEEKLY_HOURS."));

		doThrow(new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SCENARIO_VALUE",
				"Invalid value for AVAILABLE_WEEKLY_HOURS: a week has only 168 hours."))
				.when(service).evaluateAdHoc(any(), any());
		mvc.perform(post(EVALUATE).contentType(MediaType.APPLICATION_JSON)
				.content("{\"modifications\":{\"AVAILABLE_WEEKLY_HOURS\":200}}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_SCENARIO_VALUE"));
	}

	@Test
	void the_existing_saved_scenario_evaluation_endpoint_is_unchanged() throws Exception {
		UUID id = UUID.randomUUID();
		when(service.evaluate(id)).thenReturn(sample(List.of()));
		mvc.perform(get("/api/v1/scenarios/" + id + "/evaluate"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.baseline.requiredGoalHours").value(12.6))
				.andExpect(jsonPath("$.deltas.conflictCount").value(0));
	}

	@Test
	void saved_modification_values_are_exact_decimals_in_both_directions() throws Exception {
		UUID scenarioId = UUID.randomUUID();
		WhatIfScenario scenario = new WhatIfScenario();
		setId(scenario, scenarioId);
		ScenarioModification stored = new ScenarioModification();
		setId(stored, UUID.randomUUID());
		stored.setScenario(scenario);
		stored.setFieldName("SAVINGS_TARGET");
		stored.setNumericValue(d("500.10"));
		when(service.addModification(eq(scenarioId), eq("SAVINGS_TARGET"), any(BigDecimal.class))).thenReturn(stored);

		mvc.perform(post("/api/v1/scenarios/" + scenarioId + "/modifications")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"fieldName\":\"SAVINGS_TARGET\",\"newValue\":500.10}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.fieldName").value("SAVINGS_TARGET"))
				.andExpect(jsonPath("$.newValue").value(500.1));

		ArgumentCaptor<BigDecimal> value = ArgumentCaptor.forClass(BigDecimal.class);
		verify(service).addModification(eq(scenarioId), eq("SAVINGS_TARGET"), value.capture());
		assertEquals(d("500.10"), value.getValue());
	}

	@Test
	void a_negative_saved_value_is_rejected_by_validation() throws Exception {
		UUID scenarioId = UUID.randomUUID();
		mvc.perform(post("/api/v1/scenarios/" + scenarioId + "/modifications")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"fieldName\":\"SAVINGS_TARGET\",\"newValue\":-5}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
		verify(service, never()).addModification(any(), any(), any());
	}

	private static void setId(Object entity, UUID id) {
		try {
			java.lang.reflect.Field field = entity.getClass().getDeclaredField("id");
			field.setAccessible(true);
			field.set(entity, id);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}
}
