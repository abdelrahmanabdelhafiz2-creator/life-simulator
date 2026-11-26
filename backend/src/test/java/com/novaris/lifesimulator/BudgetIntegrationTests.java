package com.novaris.lifesimulator;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class BudgetIntegrationTests {

	private static final String PASSWORD = "correct-horse-battery-staple";

	@Autowired
	private MockMvc mockMvc;

	@Test
	void incomeCrudAndExpenseCrudAreAvailableToOwner() throws Exception {
		MockHttpSession session = login(uniqueEmail());

		MvcResult incomeResult = mockMvc.perform(post("/api/v1/income").with(csrf()).session(session)
				.contentType("application/json")
				.content("""
						{"title":"Salary","amount":1000.10,"frequency":"MONTHLY","category":"Work"}
						"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.title").value("Salary"))
				.andExpect(jsonPath("$.amount").value(1000.10))
				.andReturn();
		String incomeId = jsonField(incomeResult, "id");

		mockMvc.perform(get("/api/v1/income/" + incomeId).session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.category").value("Work"));
		mockMvc.perform(put("/api/v1/income/" + incomeId).with(csrf()).session(session)
				.contentType("application/json")
				.content("""
						{"title":"Updated salary","amount":1200.20,"frequency":"MONTHLY","category":"Work"}
						"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.amount").value(1200.20));

		MvcResult expenseResult = mockMvc.perform(post("/api/v1/expenses").with(csrf()).session(session)
				.contentType("application/json")
				.content("""
						{"title":"Rent","amount":300.05,"frequency":"MONTHLY","category":"Home"}
						"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.title").value("Rent"))
				.andReturn();
		String expenseId = jsonField(expenseResult, "id");

		mockMvc.perform(get("/api/v1/expenses").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(expenseId));
		mockMvc.perform(delete("/api/v1/income/" + incomeId).with(csrf()).session(session))
				.andExpect(status().isNoContent());
		mockMvc.perform(delete("/api/v1/expenses/" + expenseId).with(csrf()).session(session))
				.andExpect(status().isNoContent());
	}

	@Test
	void budgetRejectsInvalidRequestsAndUnauthenticatedAccess() throws Exception {
		// Without a session every budget endpoint is 401, even for an invalid body: authentication comes first.
		mockMvc.perform(get("/api/v1/income")).andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/v1/income").with(csrf()).contentType("application/json")
				.content("""
						{"title":"","amount":0,"frequency":"YEARLY","category":""}
						"""))
				.andExpect(status().isUnauthorized());

		// With a session the same payloads are validation failures (400), not server errors.
		MockHttpSession session = login(uniqueEmail());
		mockMvc.perform(post("/api/v1/income").with(csrf()).session(session).contentType("application/json")
				.content("""
						{"title":"","amount":0,"frequency":"YEARLY","category":""}
						"""))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/expenses").with(csrf()).session(session).contentType("application/json")
				.content("""
						{"title":"Food","amount":-1,"frequency":"WEEKLY","category":"Living"}
						"""))
				.andExpect(status().isBadRequest());
	}

	@Test
	void usersCannotAccessEachOthersBudgetEntriesAndMissingEntriesAreNotFound() throws Exception {
		MockHttpSession ownerSession = login(uniqueEmail());
		MvcResult result = mockMvc.perform(post("/api/v1/income").with(csrf()).session(ownerSession)
				.contentType("application/json")
				.content("""
						{"title":"Private","amount":10.00,"frequency":"MONTHLY","category":"Other"}
						"""))
				.andExpect(status().isCreated())
				.andReturn();
		String incomeId = jsonField(result, "id");
		MockHttpSession otherSession = login(uniqueEmail());

		mockMvc.perform(get("/api/v1/income/" + incomeId).session(otherSession))
				.andExpect(status().isNotFound());
		mockMvc.perform(put("/api/v1/income/" + incomeId).with(csrf()).session(otherSession)
				.contentType("application/json")
				.content("""
						{"title":"Tampered","amount":20.00,"frequency":"MONTHLY","category":"Other"}
						"""))
				.andExpect(status().isNotFound());
		mockMvc.perform(delete("/api/v1/income/" + incomeId).with(csrf()).session(otherSession))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/v1/expenses/" + UUID.randomUUID()).session(ownerSession))
				.andExpect(status().isNotFound());
	}

	@Test
	void budgetSummaryNormalizesWeeklyAmountsAndPreservesDecimalPrecision() throws Exception {
		MockHttpSession session = login(uniqueEmail());
		create(session, "/api/v1/income", """
				{"title":"Monthly","amount":100.10,"frequency":"MONTHLY","category":"Work"}
				""");
		create(session, "/api/v1/income", """
				{"title":"Weekly","amount":25.25,"frequency":"WEEKLY","category":"Side"}
				""");
		create(session, "/api/v1/expenses", """
				{"title":"Monthly expense","amount":10.05,"frequency":"MONTHLY","category":"Home"}
				""");
		create(session, "/api/v1/expenses", """
				{"title":"Weekly expense","amount":2.35,"frequency":"WEEKLY","category":"Food"}
				""");

		mockMvc.perform(get("/api/v1/budget/summary").session(session))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalMonthlyIncome").value(209.52))
				.andExpect(jsonPath("$.totalMonthlyExpenses").value(20.23))
				.andExpect(jsonPath("$.remainingMonthlyBalance").value(189.29))
				.andExpect(jsonPath("$.incomeEntriesCount").value(2))
				.andExpect(jsonPath("$.expenseEntriesCount").value(2));
	}

	private void create(MockHttpSession session, String endpoint, String body) throws Exception {
		mockMvc.perform(post(endpoint).with(csrf()).session(session).contentType("application/json").content(body))
				.andExpect(status().isCreated());
	}

	private MockHttpSession login(String email) throws Exception {
		mockMvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json")
				.content("""
						{"fullName":"Budget Test","email":"%s","password":"%s",
						 "securityQuestions":[
							{"questionId":"first_school","answer":"Oak Creek Elementary"},
							{"questionId":"first_pet","answer":"Barnaby"},
							{"questionId":"childhood_city","answer":"Seattle"}
						 ]}
						""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated());
		MvcResult result = mockMvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
				.content("""
						{"email":"%s","password":"%s"}
						""".formatted(email, PASSWORD)))
				.andExpect(status().isOk())
				.andReturn();
		return (MockHttpSession) result.getRequest().getSession(false);
	}

	private String jsonField(MvcResult result, String field) {
		String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
		return body.substring(body.indexOf("\"" + field + "\":") + field.length() + 3).split("\"")[1];
	}

	private String uniqueEmail() {
		return "budget-" + UUID.randomUUID() + "@example.test";
	}
}
