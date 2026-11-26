package com.novaris.lifesimulator;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class FullStackDomainIntegrationTests {

	private static final String PASSWORD = "correct-horse-battery-staple";

	@Autowired private MockMvc mockMvc;
	@Autowired private ObjectMapper objectMapper;

	@Test
	void milestonesDependenciesScenariosAssistantAndAccountDeletionPersistCorrectly() throws Exception {
		String email = "fullstack-" + UUID.randomUUID() + "@example.test";
		MockHttpSession session = registerAndLogin(email);

		// Create two goals
		String goalA = createGoal(session, "Save for Laptop", "2027-01-15", 2, 500);
		String goalB = createGoal(session, "Build Portfolio App", "2027-05-01", 8, 100);

		// Add milestone to goalA -> progress becomes 100% and status COMPLETED when completed=true
		MvcResult msRes = mockMvc.perform(post("/api/v1/goals/" + goalA + "/milestones").with(csrf()).session(session)
				.contentType("application/json")
				.content("""
						{"title":"Set aside first half","targetDate":"2026-12-01","completed":true,"sortOrder":0}
						"""))
				.andExpect(status().isCreated())
				.andExpect(header().exists("X-Request-Id"))
				.andReturn();
		String msId = field(msRes, "id");

		mockMvc.perform(get("/api/v1/goals/" + goalA).session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("COMPLETED"))
				.andExpect(jsonPath("$.milestones[0].id").value(msId));

		// Link dependency goalB -> depends on goalA, and reject cycle goalA -> goalB
		mockMvc.perform(post("/api/v1/goals/" + goalB + "/dependencies").with(csrf()).session(session)
				.contentType("application/json")
				.content("{\"dependsOnGoalId\":\"" + goalA + "\"}"))
				.andExpect(status().isCreated());

		mockMvc.perform(post("/api/v1/goals/" + goalA + "/dependencies").with(csrf()).session(session)
				.contentType("application/json")
				.content("{\"dependsOnGoalId\":\"" + goalB + "\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("CIRCULAR_DEPENDENCY"));

		// Schedule event and scenario evaluation without mutating baseline
		mockMvc.perform(post("/api/v1/schedule-events").with(csrf()).session(session)
				.contentType("application/json")
				.content("""
						{"title":"University","dayOfWeek":1,"startTime":"09:00:00","durationMinutes":180,"recurrence":"WEEKLY","eventType":"FIXED","category":"Education","priority":"HIGH","status":"SCHEDULED"}
						"""))
				.andExpect(status().isCreated());

		MvcResult scnRes = mockMvc.perform(post("/api/v1/scenarios").with(csrf()).session(session)
				.contentType("application/json")
				.content("{\"name\":\"Lower expenses\"}"))
				.andExpect(status().isCreated())
				.andReturn();
		String scnId = field(scnRes, "id");

		mockMvc.perform(post("/api/v1/scenarios/" + scnId + "/modifications").with(csrf()).session(session)
				.contentType("application/json")
				.content("{\"fieldName\":\"SAVINGS_TARGET\",\"newValue\":150.0}"))
				.andExpect(status().isCreated());

		mockMvc.perform(get("/api/v1/scenarios/" + scnId + "/evaluate").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.scenario.savingsTarget").value(150.0));

		// Assistant status & deterministic interpretation
		mockMvc.perform(get("/api/v1/assistant/status").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.deterministicEngineActive").value(true));

		mockMvc.perform(post("/api/v1/assistant/interpret").with(csrf()).session(session)
				.contentType("application/json")
				.content("{\"message\":\"Can I fit another 4 hour commitment?\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.intent").value("capacity"));

		// Permanent account deletion invalidates session and removes user
		mockMvc.perform(post("/api/v1/users/me/delete").with(csrf()).session(session)
				.contentType("application/json")
				.content("{\"currentPassword\":\"" + PASSWORD + "\",\"confirmation\":\"DELETE\"}"))
				.andExpect(status().isOk());

		mockMvc.perform(get("/api/v1/users/me").session(session))
				.andExpect(status().isUnauthorized());
	}

	private String createGoal(MockHttpSession session, String title, String targetDate, int hours, int budget) throws Exception {
		MvcResult res = mockMvc.perform(post("/api/v1/goals").with(csrf()).session(session)
				.contentType("application/json")
				.content("""
						{"title":"%s","description":"test","category":"Career","priority":"HIGH","targetDate":"%s","requiredWeeklyHours":%d,"estimatedBudget":%d,"status":"IN_PROGRESS","progressPercent":25}
						""".formatted(title, targetDate, hours, budget)))
				.andExpect(status().isCreated())
				.andReturn();
		return field(res, "id");
	}

	private MockHttpSession registerAndLogin(String email) throws Exception {
		String body = """
				{"fullName":"Integration User","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json").content(body))
				.andExpect(status().isCreated());
		MvcResult login = mockMvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
				.content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(status().isOk())
				.andReturn();
		return (MockHttpSession) login.getRequest().getSession(false);
	}

	private String field(MvcResult result, String name) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).get(name).asString();
	}
}

