package com.novaris.lifesimulator.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.Base64;

import org.junit.jupiter.api.Test;

import com.novaris.lifesimulator.config.AiProperties;

/** Pure tests (no Spring, no database). Keys are generated per run; nothing secret is embedded in the source. */
class SecretCipherTests {

	static String randomKey() {
		byte[] key = new byte[32];
		new SecureRandom().nextBytes(key);
		return Base64.getEncoder().encodeToString(key);
	}

	static SecretCipher cipher(String key) {
		AiProperties properties = new AiProperties();
		properties.setSecretKey(key);
		return new SecretCipher(properties);
	}

	@Test
	void a_value_round_trips_and_the_ciphertext_does_not_reveal_it() {
		SecretCipher cipher = cipher(randomKey());
		String stored = cipher.encrypt("sk-very-secret-value", "personal:user-1");
		assertTrue(stored.startsWith("v1:"));
		assertFalse(stored.contains("secret"));
		assertEquals("sk-very-secret-value", cipher.decrypt(stored, "personal:user-1"));
	}

	@Test
	void every_encryption_uses_a_fresh_iv() {
		SecretCipher cipher = cipher(randomKey());
		assertNotEquals(cipher.encrypt("same", "ctx"), cipher.encrypt("same", "ctx"));
	}

	@Test
	void a_ciphertext_copied_to_another_account_does_not_decrypt() {
		SecretCipher cipher = cipher(randomKey());
		String stored = cipher.encrypt("key-of-user-1", "personal:user-1");
		LlmException e = assertThrows(LlmException.class, () -> cipher.decrypt(stored, "personal:user-2"));
		assertEquals(LlmException.Failure.NOT_CONFIGURED, e.failure());
		assertFalse(e.getMessage().contains("key-of-user-1"));
	}

	@Test
	void a_tampered_ciphertext_is_rejected() {
		SecretCipher cipher = cipher(randomKey());
		String stored = cipher.encrypt("value", "ctx");
		byte[] raw = Base64.getDecoder().decode(stored.substring(3));
		raw[raw.length - 1] ^= 0x01;
		String tampered = "v1:" + Base64.getEncoder().encodeToString(raw);
		assertThrows(LlmException.class, () -> cipher.decrypt(tampered, "ctx"));
	}

	@Test
	void a_different_server_key_cannot_read_stored_values() {
		String stored = cipher(randomKey()).encrypt("value", "ctx");
		assertThrows(LlmException.class, () -> cipher(randomKey()).decrypt(stored, "ctx"));
	}

	@Test
	void without_a_configured_key_storing_is_refused_instead_of_falling_back_to_clear_text() {
		SecretCipher cipher = cipher("");
		assertFalse(cipher.isAvailable());
		LlmException e = assertThrows(LlmException.class, () -> cipher.encrypt("value", "ctx"));
		assertTrue(e.getMessage().contains("LIFESIMULATOR_SECRET_KEY"));
	}

	@Test
	void a_malformed_server_key_stops_start_up() {
		assertThrows(IllegalStateException.class, () -> cipher("not-base64!!"));
		assertThrows(IllegalStateException.class, () -> cipher(Base64.getEncoder().encodeToString(new byte[16])));
	}
}
