package com.novaris.lifesimulator;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityIntegrationTests {

	private static final String PASSWORD = "correct-horse-battery-staple";
	private static final String GOAL = """
			{"title":"Security goal","description":"Ownership test","category":"Testing",
			"priority":"HIGH","targetDate":"2030-01-01","requiredWeeklyHours":5,
			"estimatedBudget":100,"status":"PLANNING","progressPercent":0}
			""";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void registrationIsSuccessfulAndDoesNotAuthenticate() throws Exception {
		String email = uniqueEmail();
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(registerJson(email)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.email").value(email));

		mockMvc.perform(get("/api/v1/users/me"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void duplicateRegistrationReturnsConflict() throws Exception {
		String email = uniqueEmail();
		register(email);

		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(registerJson(email)))
				.andExpect(status().isConflict());
	}

	@Test
	void invalidCredentialsReturnUnauthorized() throws Exception {
		mockMvc.perform(post("/api/v1/auth/login").with(csrf())
				.contentType("application/json")
				.content(registerJson(uniqueEmail())))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void loginPersistsAuthenticationAcrossRequestsAndLogoutInvalidatesIt() throws Exception {
		String email = uniqueEmail();
		register(email);
		MockHttpSession session = login(email);

		mockMvc.perform(get("/api/v1/users/me").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email));

		mockMvc.perform(post("/api/v1/auth/logout").with(csrf()).session(session))
				.andExpect(status().isNoContent());

		mockMvc.perform(get("/api/v1/users/me").session(session))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void csrfIsRequiredForWritesButNotReads() throws Exception {
		String email = uniqueEmail();
		register(email);
		MockHttpSession session = login(email);

		mockMvc.perform(post("/api/v1/goals").session(session)
				.contentType("application/json").content(GOAL))
				.andExpect(status().isForbidden());

		mockMvc.perform(get("/api/v1/goals").session(session))
				.andExpect(status().isOk());

		mockMvc.perform(post("/api/v1/goals").with(csrf()).session(session)
				.contentType("application/json").content(GOAL))
				.andExpect(status().isCreated());

		MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
				.andExpect(status().isNoContent())
				.andExpect(cookie().exists("XSRF-TOKEN"))
				.andExpect(cookie().httpOnly("XSRF-TOKEN", false))
				.andExpect(cookie().path("XSRF-TOKEN", "/"))
				.andReturn();
		String csrfToken = csrfResult.getResponse().getCookie("XSRF-TOKEN").getValue();
		mockMvc.perform(post("/api/v1/goals").session(session)
				.cookie(csrfResult.getResponse().getCookie("XSRF-TOKEN"))
				.header("X-XSRF-TOKEN", csrfToken)
				.contentType("application/json").content(GOAL))
				.andExpect(status().isCreated());
	}

	@Test
	void usersCannotReadUpdateOrDeleteAnotherUsersGoal() throws Exception {
		String ownerEmail = uniqueEmail();
		String otherEmail = uniqueEmail();
		register(ownerEmail);
		register(otherEmail);

		MockHttpSession ownerSession = login(ownerEmail);
		MvcResult createResult = mockMvc.perform(post("/api/v1/goals").with(csrf()).session(ownerSession)
				.contentType("application/json").content(GOAL))
				.andExpect(status().isCreated())
				.andReturn();
		JsonNode goal = objectMapper.readTree(createResult.getResponse().getContentAsString());
		String goalId = goal.get("id").asString();

		MockHttpSession otherSession = login(otherEmail);
		mockMvc.perform(get("/api/v1/goals/" + goalId).session(otherSession))
				.andExpect(status().isNotFound());
		mockMvc.perform(put("/api/v1/goals/" + goalId).with(csrf()).session(otherSession)
				.contentType("application/json").content(GOAL.replace("Security goal", "Tampered goal")))
				.andExpect(status().isNotFound());
		mockMvc.perform(delete("/api/v1/goals/" + goalId).with(csrf()).session(otherSession))
				.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/v1/goals/" + goalId).session(ownerSession))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.title").value("Security goal"));
	}

	private void register(String email) throws Exception {
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json").content(registerJson(email)))
				.andExpect(status().isCreated());
	}

	private MockHttpSession login(String email) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login").with(csrf())
				.contentType("application/json").content(loginJson(email)))
				.andExpect(status().isOk())
				.andReturn();
		return (MockHttpSession) result.getRequest().getSession(false);
	}

	private String registerJson(String email) {
		return "{\"fullName\":\"Security Test\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
	}

	private String loginJson(String email) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
	}

	private String uniqueEmail() {
		return "security-" + java.util.UUID.randomUUID() + "@example.test";
	}
}
