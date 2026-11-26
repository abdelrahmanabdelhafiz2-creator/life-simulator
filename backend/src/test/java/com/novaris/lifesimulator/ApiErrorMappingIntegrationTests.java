package com.novaris.lifesimulator;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.novaris.lifesimulator.testsupport.TestAccounts;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

/**
 * Errors raised by Spring MVC itself (unknown URL, wrong method, wrong content type, bad parameter) are client
 * errors. They must keep their 4xx status and the RFC 9457 body, not become {@code 500 INTERNAL_ERROR}.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApiErrorMappingIntegrationTests {

	@Autowired
	private MockMvc mvc;

	private Account account;

	@BeforeEach
	void register() throws Exception {
		account = TestAccounts.registerAndLogin(mvc, "errors");
	}

	@AfterEach
	void cleanUp() throws Exception {
		TestAccounts.delete(mvc, account);
	}

	@Test
	void an_unknown_url_is_404_not_500() throws Exception {
		mvc.perform(get("/api/v1/this-does-not-exist").session(account.session()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.status").value(404))
				.andExpect(jsonPath("$.code").value("NOT_FOUND"))
				.andExpect(jsonPath("$.requestId").exists());
	}

	@Test
	void a_wrong_http_method_is_405_with_an_allow_header() throws Exception {
		mvc.perform(patch("/api/v1/goals").with(csrf()).session(account.session()))
				.andExpect(status().isMethodNotAllowed())
				.andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"))
				.andExpect(header().exists("Allow"));
	}

	@Test
	void an_unsupported_content_type_is_415() throws Exception {
		mvc.perform(post("/api/v1/goals").with(csrf()).session(account.session())
				.contentType(MediaType.TEXT_PLAIN).content("not json"))
				.andExpect(status().isUnsupportedMediaType())
				.andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
	}

	@Test
	void a_malformed_path_id_is_400() throws Exception {
		mvc.perform(get("/api/v1/goals/not-a-uuid").session(account.session()))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("BAD_REQUEST"));
	}

	@Test
	void a_missing_request_body_is_400() throws Exception {
		mvc.perform(post("/api/v1/goals").with(csrf()).session(account.session()).contentType(MediaType.APPLICATION_JSON))
				.andExpect(status().isBadRequest());
	}

	@Test
	void unauthenticated_unknown_urls_are_still_401() throws Exception {
		mvc.perform(get("/api/v1/this-does-not-exist")).andExpect(status().isUnauthorized());
	}
}
