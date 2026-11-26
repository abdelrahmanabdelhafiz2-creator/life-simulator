package com.novaris.lifesimulator.testsupport;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Creates isolated, uniquely named accounts for database-backed tests and removes them again through the public
 * account-deletion endpoint (the same cascade a real user triggers). Accounts are registered with the three
 * mandatory security questions.
 */
public final class TestAccounts {

	public static final String PASSWORD = "correct-horse-battery-staple";

	private TestAccounts() {
	}

	/** A logged-in test account. */
	public record Account(String email, MockHttpSession session) {
	}

	public static String uniqueEmail(String prefix) {
		return prefix + "-" + UUID.randomUUID() + "@example.test";
	}

	public static Account registerAndLogin(MockMvc mvc, String prefix) throws Exception {
		return registerAndLoginAs(mvc, uniqueEmail(prefix));
	}

	/** Registers and logs in a specific e-mail address (used for the configured platform administrator). */
	public static Account registerAndLoginAs(MockMvc mvc, String email) throws Exception {
		mvc.perform(post("/api/v1/auth/register").with(csrf()).contentType("application/json").content("""
				{"fullName":"Test User","email":"%s","password":"%s",
				 "securityQuestions":[
					{"questionId":"first_school","answer":"Oak Creek Elementary"},
					{"questionId":"first_pet","answer":"Barnaby"},
					{"questionId":"childhood_city","answer":"Seattle"}
				 ]}
				""".formatted(email, PASSWORD))).andExpect(status().isCreated());
		MvcResult login = mvc.perform(post("/api/v1/auth/login").with(csrf()).contentType("application/json")
				.content("""
						{"email":"%s","password":"%s"}
						""".formatted(email, PASSWORD))).andExpect(status().isOk()).andReturn();
		return new Account(email, (MockHttpSession) login.getRequest().getSession(false));
	}

	/** Deletes the account and, by cascade, everything it owns. Safe to call from {@code @AfterEach}. */
	public static void delete(MockMvc mvc, Account account) throws Exception {
		mvc.perform(post("/api/v1/users/me/delete").with(csrf()).session(account.session())
				.contentType("application/json").content("""
						{"currentPassword":"%s","confirmation":"DELETE"}
						""".formatted(PASSWORD))).andExpect(status().isOk());
	}
}
