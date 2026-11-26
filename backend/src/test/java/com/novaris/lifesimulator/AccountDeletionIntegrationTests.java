package com.novaris.lifesimulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.novaris.lifesimulator.testsupport.TestAccounts;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * What happens when a user deletes their account: every row they own is removed by the database cascade, and every
 * session of that user stops working (not only the one that issued the request).
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountDeletionIntegrationTests {

	@Autowired
	private MockMvc mvc;

	@Autowired
	private ObjectMapper json;

	@Autowired
	private JdbcTemplate jdbc;

	private JsonNode body(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	private String create(Account as, String path, String payload) throws Exception {
		return body(mvc.perform(post(path).with(csrf()).session(as.session()).contentType("application/json").content(payload))
				.andExpect(status().isCreated())).get("id").asText();
	}

	private int count(String sql, Object... args) {
		Integer value = jdbc.queryForObject(sql, Integer.class, args);
		return value == null ? 0 : value;
	}

	private MockHttpSession login(String email, String password) throws Exception {
		MvcResult result = mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
				.content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password))).andExpect(status().isOk()).andReturn();
		return (MockHttpSession) result.getRequest().getSession(false);
	}

	private void deleteAccount(MockHttpSession session, String password) throws Exception {
		mvc.perform(post("/api/v1/users/me/delete").with(csrf()).session(session).contentType("application/json")
				.content("{\"currentPassword\":\"%s\",\"confirmation\":\"DELETE\"}".formatted(password))).andExpect(status().isOk());
	}

	@Test
	void deleting_an_account_removes_every_row_it_owns_and_keeps_the_audit_trail_anonymous() throws Exception {
		Account account = TestAccounts.registerAndLogin(mvc, "cascade");
		UUID userId = UUID.fromString(body(mvc.perform(get("/api/v1/users/me").session(account.session()))
				.andExpect(status().isOk())).get("userId").asText());

		String goalA = create(account, "/api/v1/goals", goal("Goal A"));
		String goalB = create(account, "/api/v1/goals", goal("Goal B"));
		create(account, "/api/v1/goals/" + goalA + "/milestones", "{\"title\":\"M1\",\"completed\":false,\"sortOrder\":0}");
		create(account, "/api/v1/goals/" + goalB + "/dependencies", "{\"dependsOnGoalId\":\"" + goalA + "\"}");
		create(account, "/api/v1/schedule-events", """
				{"title":"Class","dayOfWeek":1,"startTime":"09:00:00","durationMinutes":60,"recurrence":"WEEKLY","eventType":"FIXED","category":"Education"}
				""");
		create(account, "/api/v1/income", "{\"title\":\"Salary\",\"amount\":1000,\"frequency\":\"MONTHLY\",\"category\":\"Work\"}");
		create(account, "/api/v1/expenses", "{\"title\":\"Rent\",\"amount\":400,\"frequency\":\"MONTHLY\",\"category\":\"Home\"}");
		create(account, "/api/v1/scenarios", "{\"name\":\"S\",\"modifications\":{\"MONTHLY_INCOME\":1,\"MONTHLY_EXPENSES\":2}}");

		// Everything exists before the deletion (otherwise "zero afterwards" would prove nothing).
		assertEquals(1, count("select count(*) from users where id = ?", userId));
		assertEquals(1, count("select count(*) from user_profiles where user_id = ?", userId));
		assertEquals(1, count("select count(*) from user_preferences where user_id = ?", userId));
		assertEquals(3, count("select count(*) from user_security_questions where user_id = ?", userId));
		assertEquals(2, count("select count(*) from life_goals where owner_user_id = ?", userId));
		assertEquals(1, count("select count(*) from goal_milestones where goal_id in (select id from life_goals where owner_user_id = ?)", userId));
		assertEquals(1, count("select count(*) from goal_dependencies where goal_id in (select id from life_goals where owner_user_id = ?)", userId));
		assertEquals(1, count("select count(*) from schedule_events where owner_user_id = ?", userId));
		assertEquals(1, count("select count(*) from income_entries where owner_user_id = ?", userId));
		assertEquals(1, count("select count(*) from expense_entries where owner_user_id = ?", userId));
		assertEquals(1, count("select count(*) from what_if_scenarios where owner_user_id = ?", userId));
		assertEquals(2, count("select count(*) from scenario_modifications where scenario_id in (select id from what_if_scenarios where owner_user_id = ?)", userId));
		assertTrue(count("select count(*) from audit_logs where user_id = ?", userId) > 0, "registration and login are audited");

		TestAccounts.delete(mvc, account);

		assertEquals(0, count("select count(*) from users where id = ?", userId));
		assertEquals(0, count("select count(*) from user_profiles where user_id = ?", userId));
		assertEquals(0, count("select count(*) from user_preferences where user_id = ?", userId));
		assertEquals(0, count("select count(*) from user_security_questions where user_id = ?", userId));
		assertEquals(0, count("select count(*) from life_goals where owner_user_id = ?", userId));
		assertEquals(0, count("select count(*) from schedule_events where owner_user_id = ?", userId));
		assertEquals(0, count("select count(*) from income_entries where owner_user_id = ?", userId));
		assertEquals(0, count("select count(*) from expense_entries where owner_user_id = ?", userId));
		assertEquals(0, count("select count(*) from what_if_scenarios where owner_user_id = ?", userId));
		// Child tables without their own owner column: nothing may be left that points at a removed parent.
		assertEquals(0, count("select count(*) from goal_milestones m left join life_goals g on g.id = m.goal_id where g.id is null"));
		assertEquals(0, count("select count(*) from goal_dependencies d left join life_goals g on g.id = d.goal_id where g.id is null"));
		assertEquals(0, count("select count(*) from scenario_modifications s left join what_if_scenarios w on w.id = s.scenario_id where w.id is null"));

		// Audit history is kept, but no longer linked to the person.
		assertEquals(0, count("select count(*) from audit_logs where user_id = ?", userId));
		assertEquals(1, count("select count(*) from audit_logs where event_type = 'USER_ACCOUNT_DELETED' and metadata ->> 'deletedAccountId' = ? and user_id is null", userId.toString()));
	}

	@Test
	void deleting_an_account_ends_every_session_of_that_user_even_if_the_email_is_registered_again() throws Exception {
		Account first = TestAccounts.registerAndLogin(mvc, "sessions");
		MockHttpSession otherDevice = login(first.email(), TestAccounts.PASSWORD);
		mvc.perform(get("/api/v1/users/me").session(otherDevice)).andExpect(status().isOk());

		deleteAccount(first.session(), TestAccounts.PASSWORD);

		// The same email is registered again, as a brand new account with other data.
		String newPassword = "a-completely-different-pass-1";
		mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json").content("""
				{"fullName":"Second Owner","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Pine Hill"},
					{"questionId":"first_pet","answer":"Rex"},
					{"questionId":"childhood_city","answer":"Oslo"}
				 ]}
				""".formatted(first.email(), newPassword))).andExpect(status().isCreated());

		// The old session of the deleted account must not be able to act as the new account.
		mvc.perform(get("/api/v1/users/me").session(otherDevice)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/goals").session(otherDevice)).andExpect(status().isUnauthorized());

		// The new account itself works.
		MockHttpSession fresh = login(first.email(), newPassword);
		mvc.perform(get("/api/v1/users/me").session(fresh)).andExpect(status().isOk())
				.andExpect(jsonPath("$.fullName").value("Second Owner"));
		deleteAccount(fresh, newPassword);
	}

	private static String goal(String title) {
		return """
				{"title":"%s","description":"d","category":"Work","priority":"HIGH","targetDate":"2027-06-30","requiredWeeklyHours":5,"estimatedBudget":100,"status":"PLANNING","progressPercent":0}
				""".formatted(title);
	}
}
