package com.novaris.lifesimulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import jakarta.servlet.Filter;

import com.novaris.lifesimulator.entity.PasswordResetToken;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserProfile;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.entity.UserSecurityQuestion;
import com.novaris.lifesimulator.repository.PasswordResetTokenRepository;
import com.novaris.lifesimulator.repository.RecoveryRateLimitRepository;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.repository.UserProfileRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;
import com.novaris.lifesimulator.security.RecoveryRateLimiter;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityIntegrationTests {

	private static final String PASSWORD = "correct-horse-battery-staple";
	private static final String DEFAULT_QUESTIONS = """
			,"securityQuestions":[
				{"questionId":"first_school","answer":"Oak Creek Elementary"},
				{"questionId":"first_pet","answer":"Barnaby"},
				{"questionId":"childhood_city","answer":"Seattle"}
			]
			""";
	private static final String GOAL = """
			{"title":"Security goal","description":"Ownership test","category":"Testing",
			"priority":"HIGH","targetDate":"2030-01-01","requiredWeeklyHours":5,
			"estimatedBudget":100,"status":"PLANNING","progressPercent":0}
			""";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private UserProfileRepository profileRepository;

	@Autowired
	private UserPreferencesRepository preferencesRepository;

	@Autowired
	private UserSecurityQuestionRepository securityQuestionRepository;

	@Autowired
	private PasswordResetTokenRepository passwordResetTokenRepository;

	@Autowired
	private RecoveryRateLimitRepository recoveryRateLimitRepository;

	@Autowired
	private RecoveryRateLimiter recoveryRateLimiter;

	@Autowired
	private PasswordEncoder passwordEncoder;

	@Autowired
	private SecurityFilterChain securityFilterChain;

	@Autowired
	private CookieCsrfTokenRepository csrfTokenRepository;

	@BeforeEach
	void resetCsrfTokenRepository() {
		restoreProductionCsrfRepository();
	}

	@AfterEach
	void cleanupCsrfTokenRepository() {
		restoreProductionCsrfRepository();
	}

	private void restoreProductionCsrfRepository() {
		for (Filter filter : securityFilterChain.getFilters()) {
			if (filter instanceof CsrfFilter csrfFilter) {
				ReflectionTestUtils.setField(csrfFilter, "tokenRepository", csrfTokenRepository);
			}
		}
	}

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
				.content(loginJson(uniqueEmail())))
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
		restoreProductionCsrfRepository();

		mockMvc.perform(post("/api/v1/goals").session(session)
				.contentType("application/json").content(GOAL))
				.andExpect(status().isForbidden());

		mockMvc.perform(get("/api/v1/goals").session(session))
				.andExpect(status().isOk());

		mockMvc.perform(post("/api/v1/goals").with(csrf()).session(session)
				.contentType("application/json").content(GOAL))
				.andExpect(status().isCreated());

		restoreProductionCsrfRepository();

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

	@Test
	void registrationRejectedWhenSecurityQuestionsMissing() throws Exception {
		String email = uniqueEmail();
		String json = "{\"fullName\":\"Security Test\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void registrationRejectedWithFewerThanThreeQuestions() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest());
	}

	@Test
	void registrationRejectedWithMoreThanThreeQuestions() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"},
					{"questionId":"dream_job","answer":"Astronaut"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest());
	}

	@Test
	void registrationRejectedWhenQuestionIdsDuplicated() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_school","answer":"Another Elementary"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void registrationRejectedWhenQuestionIdIsUnknown() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"unknown_custom_question","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void registrationRejectedWhenAnswerIsBlank() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"   "},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest());
	}

	@Test
	void registrationRejectedWhenTrimmedAnswerHasFewerThanThreeCharacters() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"  ab  "},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
	}

	@Test
	void successfulRegistrationPersistsThreeOrderedHashedSecurityQuestions() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isCreated());

		User user = userRepository.findByEmail(email).orElseThrow();
		List<UserSecurityQuestion> questions = securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId());
		assertEquals(3, questions.size());

		assertEquals((short) 1, questions.get(0).getQuestionNumber());
		assertEquals("first_school", questions.get(0).getQuestionId());
		assertNotEquals("Oak Creek Elementary", questions.get(0).getAnswerHash());
		assertTrue(passwordEncoder.matches("oak creek elementary", questions.get(0).getAnswerHash()));

		assertEquals((short) 2, questions.get(1).getQuestionNumber());
		assertEquals("first_pet", questions.get(1).getQuestionId());
		assertNotEquals("Barnaby", questions.get(1).getAnswerHash());
		assertTrue(passwordEncoder.matches("barnaby", questions.get(1).getAnswerHash()));

		assertEquals((short) 3, questions.get(2).getQuestionNumber());
		assertEquals("childhood_city", questions.get(2).getQuestionId());
		assertNotEquals("Seattle", questions.get(2).getAnswerHash());
		assertTrue(passwordEncoder.matches("seattle", questions.get(2).getAnswerHash()));
	}

	@Test
	void failedRegistrationDoesNotLeaveBehindPartiallyCreatedUserOrRelatedRecords() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"unknown_question","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest());

		assertTrue(userRepository.findByEmail(email).isEmpty());
	}

	@Test
	void existingAccountWithoutSecurityQuestionsCanStillLogin() throws Exception {
		String email = uniqueEmail();
		User user = userRepository.save(new User(email, passwordEncoder.encode(PASSWORD), "PERSONAL"));
		profileRepository.save(new UserProfile(user, "Legacy User"));
		preferencesRepository.save(new UserPreferences(user, "light", "English", true, new BigDecimal("40.00"), BigDecimal.ZERO));

		assertTrue(securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId()).isEmpty());

		MockHttpSession session = login(email);
		mockMvc.perform(get("/api/v1/users/me").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email));
	}

	@Test
	void authenticatedUserCanUpdateSecurityQuestions() throws Exception {
		String email = uniqueEmail();
		register(email);
		MockHttpSession session = login(email);

		String updateJson = """
				{"currentPassword":"%s","questions":[
					{"questionId":"favorite_book","answer":"The Hobbit"},
					{"questionId":"mother_maiden_name","answer":"Smith"},
					{"questionId":"dream_job","answer":"Architect"}
				]}
				""".formatted(PASSWORD);
		mockMvc.perform(post("/api/v1/security-questions").with(csrf()).session(session)
				.contentType("application/json")
				.content(updateJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.message").value("Security questions saved successfully."));

		User user = userRepository.findByEmail(email).orElseThrow();
		List<UserSecurityQuestion> questions = securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId());
		assertEquals(3, questions.size());
		assertEquals("favorite_book", questions.get(0).getQuestionId());
		assertEquals("mother_maiden_name", questions.get(1).getQuestionId());
		assertEquals("dream_job", questions.get(2).getQuestionId());
		// The new answers must be BCrypt-hashed the same way as at registration (normalised: trimmed + lower-cased).
		assertTrue(passwordEncoder.matches("the hobbit", questions.get(0).getAnswerHash()));
	}

	@Test
	void updatingSecurityQuestionsWithWrongPasswordIsRejectedAndKeepsExistingQuestions() throws Exception {
		String email = uniqueEmail();
		register(email);
		MockHttpSession session = login(email);
		User user = userRepository.findByEmail(email).orElseThrow();
		List<UserSecurityQuestion> before = securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId());
		assertEquals(3, before.size());

		String updateJson = """
				{"currentPassword":"definitely-not-the-password","questions":[
					{"questionId":"favorite_book","answer":"The Hobbit"},
					{"questionId":"mother_maiden_name","answer":"Smith"},
					{"questionId":"dream_job","answer":"Architect"}
				]}
				""";
		mockMvc.perform(post("/api/v1/security-questions").with(csrf()).session(session)
				.contentType("application/json")
				.content(updateJson))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.code").value("INVALID_PASSWORD"));

		assertQuestionsUnchanged(user, before);

		// The session must still be usable: a wrong re-authentication password is not a logout.
		mockMvc.perform(get("/api/v1/users/me").session(session))
				.andExpect(status().isOk());
	}

	@Test
	void updatingSecurityQuestionsWithoutPasswordIsRejectedAndKeepsExistingQuestions() throws Exception {
		String email = uniqueEmail();
		register(email);
		MockHttpSession session = login(email);
		User user = userRepository.findByEmail(email).orElseThrow();
		List<UserSecurityQuestion> before = securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId());

		String missingPassword = """
				{"questions":[
					{"questionId":"favorite_book","answer":"The Hobbit"},
					{"questionId":"mother_maiden_name","answer":"Smith"},
					{"questionId":"dream_job","answer":"Architect"}
				]}
				""";
		mockMvc.perform(post("/api/v1/security-questions").with(csrf()).session(session)
				.contentType("application/json")
				.content(missingPassword))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

		String blankPassword = missingPassword.replace("{\"questions\"", "{\"currentPassword\":\"   \",\"questions\"");
		mockMvc.perform(post("/api/v1/security-questions").with(csrf()).session(session)
				.contentType("application/json")
				.content(blankPassword))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

		assertQuestionsUnchanged(user, before);
	}

	@Test
	void invalidQuestionIdsProduceIdenticalRecoveryResponsesForRealAndNonexistentAccounts() throws Exception {
		String realEmail = uniqueEmail();
		register(realEmail);
		String ghostEmail = uniqueEmail();

		Map<String, Object> real = verifyWithMismatchedQuestionIds(realEmail);
		Map<String, Object> ghost = verifyWithMismatchedQuestionIds(ghostEmail);

		assertEquals(400, real.get("status"));
		assertEquals("INVALID_ANSWER", real.get("code"));
		assertEquals("Incorrect answer.", real.get("detail"));

		// The whole body (status, code, title, detail, instance, any optional fields) must match.
		// requestId is generated per request, so it is the only field allowed to differ.
		real.remove("requestId");
		ghost.remove("requestId");
		assertEquals(ghost, real);
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> verifyWithMismatchedQuestionIds(String email) throws Exception {
		MockHttpSession recoverySession = new MockHttpSession();
		MvcResult startResult = mockMvc.perform(post("/api/v1/auth/recovery/start").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content("{\"accountIdentifier\":\"" + email + "\"}"))
				.andExpect(status().isOk())
				.andReturn();
		String token = objectMapper.readTree(startResult.getResponse().getContentAsString())
				.get("recoverySession").asString();

		String json = """
				{"recoverySession":"%s",
				 "answers":[
					{"questionId":"favorite_book","answer":"Oak Creek Elementary"},
					{"questionId":"dream_job","answer":"Barnaby"},
					{"questionId":"mother_maiden_name","answer":"Seattle"}
				 ]}
				""".formatted(token);
		MvcResult verifyResult = mockMvc.perform(post("/api/v1/auth/recovery/verify").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content(json))
				.andReturn();
		return (Map<String, Object>) objectMapper.readValue(verifyResult.getResponse().getContentAsString(), Map.class);
	}

	private void assertQuestionsUnchanged(User user, List<UserSecurityQuestion> before) {
		List<UserSecurityQuestion> after = securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId());
		assertEquals(before.size(), after.size());
		for (int i = 0; i < before.size(); i++) {
			assertEquals(before.get(i).getId(), after.get(i).getId());
			assertEquals(before.get(i).getQuestionId(), after.get(i).getQuestionId());
			assertEquals(before.get(i).getAnswerHash(), after.get(i).getAnswerHash());
		}
	}

	@Test
	void registrationRejectsDuplicateAnswers() throws Exception {
		String email = uniqueEmail();
		String json = """
				{"fullName":"Security Test","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek"},
					{"questionId":"first_pet","answer":"oak creek"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD);
		mockMvc.perform(post("/api/v1/auth/register").with(csrf())
				.contentType("application/json")
				.content(json))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
				.andExpect(jsonPath("$.detail").value("All security question answers must be different."));

		assertTrue(userRepository.findByEmail(email).isEmpty());
	}

	@Test
	void updatingSecurityQuestionsRejectsDuplicateAnswers() throws Exception {
		String email = uniqueEmail();
		register(email);
		MockHttpSession session = login(email);

		String updateJson = """
				{"currentPassword":"%s","questions":[
					{"questionId":"favorite_book","answer":"The Hobbit"},
					{"questionId":"mother_maiden_name","answer":"the hobbit "},
					{"questionId":"dream_job","answer":"Architect"}
				]}
				""".formatted(PASSWORD);
		mockMvc.perform(post("/api/v1/security-questions").with(csrf()).session(session)
				.contentType("application/json")
				.content(updateJson))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
				.andExpect(jsonPath("$.detail").value("All security question answers must be different."));
	}

	@Test
	void failedRecoveryAttemptsPersistAcrossOuterRollbackAndTriggerLockout() throws Exception {
		String email = uniqueEmail();
		register(email);

		for (int attempt = 1; attempt <= 5; attempt++) {
			MockHttpSession recoverySession = new MockHttpSession();
			MvcResult startResult = mockMvc.perform(post("/api/v1/auth/recovery/start").with(csrf()).session(recoverySession)
					.contentType("application/json")
					.content("{\"accountIdentifier\":\"" + email + "\"}"))
					.andExpect(status().isOk())
					.andReturn();

			JsonNode startNode = objectMapper.readTree(startResult.getResponse().getContentAsString());
			String recoverySessionToken = startNode.get("recoverySession").asString();

			String wrongVerifyJson = """
					{"recoverySession":"%s",
					 "answers":[
						{"questionId":"first_school","answer":"Wrong Answer 1"},
						{"questionId":"first_pet","answer":"Wrong Answer 2"},
						{"questionId":"childhood_city","answer":"Wrong Answer 3"}
					 ]}
					""".formatted(recoverySessionToken);

			mockMvc.perform(post("/api/v1/auth/recovery/verify").with(csrf()).session(recoverySession)
					.contentType("application/json")
					.content(wrongVerifyJson))
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.code").value("INVALID_ANSWER"));

			String idHash = recoveryRateLimiter.hashIdentifier(email);
			var limitRecord = recoveryRateLimitRepository.findByIdentifierHash(idHash).orElseThrow();
			assertEquals(attempt, limitRecord.getFailedAttempts());
		}

		// 6th attempt should be blocked at start with 429 RECOVERY_LOCKED
		MockHttpSession blockedSession = new MockHttpSession();
		mockMvc.perform(post("/api/v1/auth/recovery/start").with(csrf()).session(blockedSession)
				.contentType("application/json")
				.content("{\"accountIdentifier\":\"" + email + "\"}"))
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.code").value("RECOVERY_LOCKED"));
	}

	@Test
	void passwordResetTokenCannotBeReusedAfterSuccessfulReset() throws Exception {
		String email = uniqueEmail();
		register(email);

		MockHttpSession recoverySession = new MockHttpSession();
		MvcResult startResult = mockMvc.perform(post("/api/v1/auth/recovery/start").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content("{\"accountIdentifier\":\"" + email + "\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.recoverySession").isNotEmpty())
				.andExpect(jsonPath("$.questions.length()").value(3))
				.andReturn();

		JsonNode startNode = objectMapper.readTree(startResult.getResponse().getContentAsString());
		String recoverySessionToken = startNode.get("recoverySession").asString();

		String verifyJson = """
				{"recoverySession":"%s",
				 "answers":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(recoverySessionToken);

		MvcResult verifyResult = mockMvc.perform(post("/api/v1/auth/recovery/verify").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content(verifyJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.resetToken").isNotEmpty())
				.andReturn();

		JsonNode verifyNode = objectMapper.readTree(verifyResult.getResponse().getContentAsString());
		String resetToken = verifyNode.get("resetToken").asString();

		String newPassword = "new-correct-horse-battery-staple";
		String resetJson = """
				{"resetToken":"%s","newPassword":"%s"}
				""".formatted(resetToken, newPassword);

		mockMvc.perform(post("/api/v1/auth/recovery/reset-password").with(csrf())
				.contentType("application/json")
				.content(resetJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.message").value("Password has been reset successfully."));

		mockMvc.perform(post("/api/v1/auth/recovery/reset-password").with(csrf())
				.contentType("application/json")
				.content(resetJson))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
	}

	@Test
	void passwordRecoveryInvalidatesOldPasswordAndAcceptsNewPassword() throws Exception {
		String email = uniqueEmail();
		register(email);

		MockHttpSession recoverySession = new MockHttpSession();
		MvcResult startResult = mockMvc.perform(post("/api/v1/auth/recovery/start").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content("{\"accountIdentifier\":\"" + email + "\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.recoverySession").isNotEmpty())
				.andExpect(jsonPath("$.questions.length()").value(3))
				.andReturn();

		JsonNode startNode = objectMapper.readTree(startResult.getResponse().getContentAsString());
		String recoverySessionToken = startNode.get("recoverySession").asString();

		String verifyJson = """
				{"recoverySession":"%s",
				 "answers":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(recoverySessionToken);

		MvcResult verifyResult = mockMvc.perform(post("/api/v1/auth/recovery/verify").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content(verifyJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.resetToken").isNotEmpty())
				.andReturn();

		JsonNode verifyNode = objectMapper.readTree(verifyResult.getResponse().getContentAsString());
		String resetToken = verifyNode.get("resetToken").asString();

		String newPassword = "new-correct-horse-battery-staple";
		String resetJson = """
				{"resetToken":"%s","newPassword":"%s"}
				""".formatted(resetToken, newPassword);

		mockMvc.perform(post("/api/v1/auth/recovery/reset-password").with(csrf())
				.contentType("application/json")
				.content(resetJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.message").value("Password has been reset successfully."));

		// Old password must be rejected
		mockMvc.perform(post("/api/v1/auth/login").with(csrf())
				.contentType("application/json")
				.content(loginJson(email)))
				.andExpect(status().isUnauthorized());

		// New password must be accepted
		String newLoginJson = "{\"email\":\"" + email + "\",\"password\":\"" + newPassword + "\"}";
		mockMvc.perform(post("/api/v1/auth/login").with(csrf())
				.contentType("application/json")
				.content(newLoginJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email));
	}

	@Test
	void expiredPasswordResetTokenIsRejected() throws Exception {
		String email = uniqueEmail();
		register(email);

		MockHttpSession recoverySession = new MockHttpSession();
		MvcResult startResult = mockMvc.perform(post("/api/v1/auth/recovery/start").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content("{\"accountIdentifier\":\"" + email + "\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.recoverySession").isNotEmpty())
				.andExpect(jsonPath("$.questions.length()").value(3))
				.andReturn();

		JsonNode startNode = objectMapper.readTree(startResult.getResponse().getContentAsString());
		String recoverySessionToken = startNode.get("recoverySession").asString();

		String verifyJson = """
				{"recoverySession":"%s",
				 "answers":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(recoverySessionToken);

		MvcResult verifyResult = mockMvc.perform(post("/api/v1/auth/recovery/verify").with(csrf()).session(recoverySession)
				.contentType("application/json")
				.content(verifyJson))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.resetToken").isNotEmpty())
				.andReturn();

		JsonNode verifyNode = objectMapper.readTree(verifyResult.getResponse().getContentAsString());
		String resetToken = verifyNode.get("resetToken").asString();

		// Expire the persisted token in the database
		User user = userRepository.findByEmail(email).orElseThrow();
		PasswordResetToken token = passwordResetTokenRepository.findAll().stream()
				.filter(t -> t.getUser().getId().equals(user.getId()) && t.getUsedAt() == null)
				.findFirst()
				.orElseThrow();
		token.setExpiresAt(Instant.now().minusSeconds(60));
		passwordResetTokenRepository.saveAndFlush(token);

		String newPassword = "new-correct-horse-battery-staple";
		String resetJson = """
				{"resetToken":"%s","newPassword":"%s"}
				""".formatted(resetToken, newPassword);

		mockMvc.perform(post("/api/v1/auth/recovery/reset-password").with(csrf())
				.contentType("application/json")
				.content(resetJson))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("EXPIRED_TOKEN"));

		// Old password still works
		mockMvc.perform(post("/api/v1/auth/login").with(csrf())
				.contentType("application/json")
				.content(loginJson(email)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email));

		// Rejected new password does not work
		String attemptedLoginJson = "{\"email\":\"" + email + "\",\"password\":\"" + newPassword + "\"}";
		mockMvc.perform(post("/api/v1/auth/login").with(csrf())
				.contentType("application/json")
				.content(attemptedLoginJson))
				.andExpect(status().isUnauthorized());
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
		return "{\"fullName\":\"Security Test\",\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"" + DEFAULT_QUESTIONS + "}";
	}

	private String loginJson(String email) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}";
	}

	private String uniqueEmail() {
		return "security-" + java.util.UUID.randomUUID() + "@example.test";
	}
}
