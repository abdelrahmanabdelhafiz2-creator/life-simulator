package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.novaris.lifesimulator.config.AiProperties;

/**
 * SSRF rules. Literal IP addresses are used for "public" hosts so the tests need no DNS and no network.
 */
class BaseUrlValidatorTests {

	private static BaseUrlValidator validator(boolean allowLocal, String... trustedHosts) {
		AiProperties properties = new AiProperties();
		properties.setAllowLocalBaseUrls(allowLocal);
		properties.setAllowedHosts(List.of(trustedHosts));
		return new BaseUrlValidator(properties);
	}

	private static void assertBlocked(BaseUrlValidator v, String url) {
		LlmException e = assertThrows(LlmException.class, () -> v.validate(url), url);
		assertEquals(LlmException.Failure.BLOCKED_URL, e.failure(), url);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"https://8.8.8.8/v1",
			"http://localhost:1234/v1",
			"http://127.0.0.1:1234/v1",
			"http://[::1]:1234/v1",
			"https://127.0.0.1:8443/v1/"})
	void legitimate_urls_are_accepted(String url) {
		validator(true).validate(url);
	}

	@Test
	void the_trailing_slash_is_removed() {
		assertEquals("http://localhost:1234/v1", validator(true).validate("http://localhost:1234/v1/"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"https://169.254.169.254/latest/meta-data",
			"https://10.0.0.5/v1",
			"https://172.16.4.4/v1",
			"https://172.31.255.254/v1",
			"https://192.168.1.10/v1",
			"https://100.64.0.1/v1",
			"https://0.0.0.0/v1",
			"https://224.0.0.1/v1",
			"https://[fd00::1]/v1",
			"https://[fe80::1]/v1",
			"https://[::ffff:10.0.0.1]/v1",
			"https://[::ffff:169.254.169.254]/v1"})
	void internal_and_metadata_addresses_are_refused(String url) {
		assertBlocked(validator(true), url);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"file:///etc/passwd",
			"ftp://8.8.8.8/",
			"gopher://8.8.8.8/",
			"javascript:alert(1)",
			"https://user:pass@8.8.8.8/v1",
			"https://8.8.8.8/v1?key=abc",
			"https://8.8.8.8/v1#frag",
			"https://8.8.8.8:99999/v1",
			"//8.8.8.8/v1",
			"not a url",
			""})
	void malformed_or_dangerous_urls_are_refused(String url) {
		assertBlocked(validator(true), url);
	}

	@Test
	void plain_http_to_an_external_host_is_refused() {
		assertBlocked(validator(true), "http://8.8.8.8/v1");
	}

	@Test
	void loopback_can_be_switched_off_by_the_operator() {
		BaseUrlValidator strict = validator(false);
		assertBlocked(strict, "http://localhost:1234/v1");
		assertBlocked(strict, "http://127.0.0.1:1234/v1");
		strict.validate("https://8.8.8.8/v1");
	}

	@Test
	void an_operator_can_trust_a_specific_internal_host() {
		BaseUrlValidator v = validator(true, "10.0.0.5");
		v.validate("http://10.0.0.5:8000/v1");
		assertBlocked(v, "https://10.0.0.6/v1");
	}

	@Test
	void a_host_that_does_not_resolve_is_refused() {
		assertBlocked(validator(true), "https://this-host-does-not-exist.invalid/v1");
	}

	@Test
	void an_overlong_url_is_refused() {
		assertBlocked(validator(true), "https://8.8.8.8/" + "a".repeat(600));
	}
}
